// Compiled alongside PadClient with PADCLIENT_TEST. Transport stays on loopback,
// credentials go into an empty build directory and events never reach SendInput.
using System;
using System.Collections.Concurrent;
using System.Globalization;
using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Threading;
using LanPad;

class PadClientTest
{
    const string IP = "10.0.0.1", NewIP = "192.168.4.10";
    static readonly TcpListener Server = new TcpListener(IPAddress.Loopback, 39761);
    static readonly BlockingCollection<string> Events = new BlockingCollection<string>();
    static readonly string Secret = Convert.ToBase64String(new byte[32]);

    static void Assert(bool ok, string message)
    {
        if (!ok) throw new Exception(message);
    }

    static void Expect(string expected)
    {
        string value;
        Assert(Events.TryTake(out value, 8000), "Timeout awaiting " + expected);
        Assert(value == expected, "Expected " + expected + ", got " + value);
    }

    static X509Certificate2 Certificate()
    {
        using (var key = ECDsa.Create(ECCurve.NamedCurves.nistP256))
        {
            var request = new CertificateRequest("CN=LanPad", key, HashAlgorithmName.SHA256);
            using (var cert = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddDays(1)))
                return new X509Certificate2(cert.Export(X509ContentType.Pfx));
        }
    }

    static SslStream Accept(X509Certificate2 cert)
    {
        Expect("connecting");
        Assert(SpinWait.SpinUntil(() => Server.Pending(), 4000), "No connection");
        var tls = new SslStream(Server.AcceptTcpClient().GetStream(), false);
        tls.ReadTimeout = tls.WriteTimeout = 4000;
        tls.AuthenticateAsServer(cert, false, SslProtocols.Tls12, false);
        return tls;
    }

    static string Read(Stream s)
    {
        StringBuilder value = new StringBuilder();
        int next;
        while ((next = s.ReadByte()) != 10)
        {
            if (next < 0) throw new EndOfStreamException();
            value.Append((char)next);
        }
        return value.ToString();
    }

    static void Send(Stream s, string text)
    {
        byte[] data = Encoding.ASCII.GetBytes(text);
        s.Write(data, 0, data.Length);
    }

    static PadClient CreateClient()
    {
        var client = new PadClient();
        client.Status += (state, detail) => Events.Add(state == "pairing" ? state + detail : state);
        client.Buttons += b => Events.Add("B" + b);
        client.Move += (x, y) => Events.Add("M" + x + "," + y);
        client.Scroll += (x, y) => Events.Add("S" + x + "," + y);
        return client;
    }

    static void Pairing(X509Certificate2 cert)
    {
        using (var client = CreateClient())
        {
            foreach (var address in new[] { "127.0.0.1", "172.32.0.1", "192.169.1.3", "10.1", "example.net", "8.8.8.8" })
            {
                client.Connect(address, true);
                Expect("error");
            }
            Assert(!Server.Pending(), "Non-private IP was used");
            client.Connect(IP, true);
            using (var tls = Accept(cert))
            {
                string pair = Read(tls);
                Assert(pair.StartsWith("PAIR "), "Missing challenge");
                byte[] challenge = Convert.FromBase64String(pair.Substring(5));
                Assert(challenge.Length == 32, "Wrong challenge length");
                byte[] hash;
                using (var sha = SHA256.Create())
                {
                    sha.TransformBlock(cert.RawData, 0, cert.RawData.Length, null, 0);
                    sha.TransformFinalBlock(challenge, 0, challenge.Length);
                    hash = sha.Hash;
                }
                long code = 0;
                for (int i = 0; i < 4; i++) code = code * 256 + hash[i];
                Send(tls, "CHE");
                Send(tls, "CK\n");
                Expect("pairing" + (code % 100000000).ToString("D8", CultureInfo.InvariantCulture));
                client.Confirm();
                Assert(Read(tls) == "OK", "Confirmation was not sent");
                Send(tls, "KEY " + Secret + "\n");
                Assert(Read(tls) == "READY" && !client.HasPairing, "Saved before CONNECTED");
                Send(tls, "CONNECTED\nB 1\nM -32 2\nB 0\nS 1 -2\nH\nB 4\n");
                Expect("connected"); Expect("B1"); Expect("M-32,2"); Expect("B0"); Expect("S1,-2"); Expect("B4");
                Assert(Read(tls) == "H" && client.HasPairing && client.SavedAddress == IP, "Heartbeat or pairing failed");
            }
            Expect("B0"); Expect("retry");
            using (var tls = Accept(cert))
            {
                Assert(Read(tls) == "AUTH " + Secret, "Reconnect must use saved credentials");
                Send(tls, "CONNECTED\nB 2\n");
                Expect("connected"); Expect("B2");
                client.Disconnect();
                Expect("B0"); Expect("offline");
            }
        }
    }

    static void SavedConnection(X509Certificate2 cert)
    {
        using (var client = CreateClient())
        {
            Assert(client.HasPairing && client.SavedAddress == IP, "Cannot reload pairing");
            client.Connect(NewIP, false);
            using (var tls = Accept(cert))
            {
                Assert(Read(tls) == "AUTH " + Secret, "Saved authentication failed");
                Send(tls, "CONNECTED\nB 1\nM 0");
                Expect("connected"); Expect("B1");
                Assert(client.SavedAddress == NewIP, "IP change not saved");
                Expect("B0"); Expect("retry"); // Five seconds of silence with a held button.
            }
            using (var tls = Accept(cert))
            {
                Read(tls);
                Send(tls, "CONNECTED\n" + new string('X', 129));
                Expect("connected"); Expect("B0"); Expect("error");
            }
            client.Connect(NewIP, false);
            using (var tls = Accept(cert))
            {
                Read(tls);
                Send(tls, "DENIED\n");
                Expect("B0"); Expect("error");
            }
            client.Connect(NewIP, false);
            using (var other = Certificate())
            {
                try
                {
                    using (var tls = Accept(other))
                        Assert(tls.ReadByte() < 0, "Credential sent to the wrong certificate");
                }
                catch (AuthenticationException) { }
                catch (IOException) { }
                Expect("B0"); Expect("error");
            }
            client.Forget();
            Expect("offline");
        }
        using (var client = CreateClient()) Assert(!client.HasPairing, "Forget did not persist");
    }

    static void CancelPending(X509Certificate2 cert)
    {
        using (var client = CreateClient())
        {
            client.Connect(IP, true);
            for (int attempt = 0; attempt < 3; attempt++)
            {
                using (var tls = Accept(cert))
                {
                    Assert(Read(tls).StartsWith("PAIR "), "Lost request");
                    Send(tls, "CHECK\n");
                    string state;
                    Assert(Events.TryTake(out state, 3000) && state.StartsWith("pairing"), "Missing code");
                    if (attempt == 0)
                    {
                        client.Connect(NewIP, true);
                        client.Confirm(); // A stale button click cannot approve the replacement request.
                        Expect("B0");
                    }
                    else if (attempt == 1)
                    {
                        Send(tls, "DENIED\n");
                        Expect("B0"); Expect("error");
                        client.Connect(IP, true);
                    }
                    else
                    {
                        client.Disconnect();
                        Expect("B0"); Expect("offline");
                    }
                }
            }
            Assert(!client.HasPairing, "Unexpected saved data");
        }
    }

    static void InterruptHandshake()
    {
        using (var started = new AutoResetEvent(false))
        using (var stopped = new AutoResetEvent(false))
        using (var client = new PadClient())
        {
            client.Status += (state, detail) =>
            {
                if (state == "connecting") started.Set();
                if (state == "offline") stopped.Set();
            };
            for (int attempt = 0; attempt < 40; ++attempt)
            {
                client.Connect(IP, true);
                Assert(started.WaitOne(1500), "No start notification");
                if (attempt % 3 == 0) Thread.Sleep(2);
                client.Disconnect();
                Assert(stopped.WaitOne(1500), "Cancellation blocked a subsequent request");
                while (Server.Pending()) Server.AcceptTcpClient().Close();
            }
        }
    }

    static void Main()
    {
        Server.Start();
        try
        {
            using (var cert = Certificate())
            {
                Pairing(cert);
                SavedConnection(cert);
                CancelPending(cert);
                InterruptHandshake();
            }
            Console.WriteLine("PadClient TLS loopback tests passed.");
        }
        finally { Server.Stop(); }
    }
}
