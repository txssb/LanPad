using System;
using System.Globalization;
using System.IO;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

namespace LanPad
{
    // One worker owns all TLS, protocol and input callbacks. The UI only replaces
    // the current request, interrupts a socket or confirms a pending comparison.
    internal sealed class PadClient : IDisposable
    {
        public event Action<string, string> Status;
        public event Action<int, int> Move, Scroll;
        public event Action<int> Buttons;

        const int Port = 39761, NormalTimeout = 5000, PairTimeout = 60000;
        readonly object gate = new object();
        readonly string file;
        readonly Thread worker;
        Request current;
        Identity saved;
        Socket active;
        bool stopping;

        sealed class Request
        {
            public string Address;
            public bool Pair, Comparing, Approved;
            public string Error;
        }

        sealed class Identity
        {
            public string Address, Pin, Secret;
        }

        sealed class Stop : Exception
        {
            public Stop(string reason) : base(reason) { }
        }

        public PadClient()
        {
            file = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                                "LanPad", "pairing.bin");
#if PADCLIENT_TEST
            file = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "test-pairing.bin");
#endif
            saved = Load();
            worker = new Thread(Run) { IsBackground = true, Name = "LanPad receiver" };
            worker.Start();
        }

        public string SavedAddress { get { lock (gate) return saved == null ? "" : saved.Address; } }
        public bool HasPairing { get { lock (gate) return saved != null; } }

#if LANPAD_USB_SETUP
        // Compiled only into the USB setup utility. Receive the public pin and
        // one-time invitation via a private pipe, never via command line or disk.
        public void Enroll(string packet)
        {
            string[] fields = packet.Trim().Split(' ');
            if (fields.Length != 3 || !PrivateAddress(fields[0]) ||
                !ValidKey(fields[1]) || !ValidKey(fields[2]))
                throw new InvalidDataException("未收到配对信息，请打开手机端并确认尚未配对。");
            lock (gate)
            {
                if (saved != null || File.Exists(file)) throw new IOException("电脑上已有配对记录。");
                // The empty address forces Save after the pinned WLAN handshake.
                saved = new Identity {Address = "", Pin = fields[1], Secret = fields[2]};
                Connect(fields[0], false);
            }
        }
#endif

        static bool PrivateAddress(string text)
        {
            IPAddress ip;
            if (!IPAddress.TryParse(text, out ip) || ip.AddressFamily != AddressFamily.InterNetwork ||
                ip.ToString() != text) return false;
            byte[] b = ip.GetAddressBytes();
            return b[0] == 10 || (b[0] == 172 && b[1] >= 16 && b[1] <= 31) ||
                   (b[0] == 192 && b[1] == 168);
        }

        public void Connect(string ip, bool pair)
        {
            Request r = new Request { Address = (ip ?? "").Trim(), Pair = pair };
            lock (gate)
            {
                if (!PrivateAddress(r.Address)) r.Error = "请输入手机显示的局域网 IPv4 地址";
                else if (!pair && saved == null) r.Error = "请先与手机配对";
                Replace(r);
            }
        }

        public void Confirm()
        {
            lock (gate)
            {
                if (current == null || !current.Comparing) return;
                current.Approved = true;
                Monitor.PulseAll(gate);
            }
        }

        public void Disconnect() { lock (gate) Replace(new Request()); }

        public void Forget()
        {
            lock (gate)
            {
                Request r = new Request();
                Replace(r);
                saved = null;
                try { if (File.Exists(file)) File.Delete(file); }
                catch (IOException) { r.Error = "无法删除本机配对文件"; }
                catch (UnauthorizedAccessException) { r.Error = "无法删除本机配对文件"; }
            }
        }

        public void Dispose()
        {
            lock (gate)
            {
                stopping = true;
                Replace(null);
            }
            // Give the input worker a chance to release a held drag on exit.
            if (Thread.CurrentThread != worker) worker.Join(250);
        }

        void Replace(Request next)
        {
            current = next;
            if (active != null) active.Close(0);
            Monitor.PulseAll(gate);
        }

        void Notify(string state, string detail)
        {
            Action<string, string> handler = Status;
            if (handler != null) handler(state, detail);
        }

        void Run()
        {
            while (true)
            {
                Request r;
                Identity identity;
                lock (gate)
                {
                    while (!stopping && current == null) Monitor.Wait(gate);
                    if (stopping) return;
                    r = current;
                    identity = saved;
                    if (r.Error != null || r.Address == null)
                    {
                        current = null;
                        Notify(r.Error == null ? "offline" : "error", r.Error ?? "");
                        continue;
                    }
                    Notify("connecting", r.Address);
                }

                string reason = "连接中断，请检查手机应用和无线网络";
                bool retry = true;
                try { Receive(r, identity); }
                catch (Stop e) { reason = e.Message; retry = false; }
                catch (TimeoutException) { reason = "请求超时，请确认手机端已打开"; }
                catch (SocketException) { reason = "无法连接，请检查手机地址和无线网络"; }
                catch (IOException) { }
                catch (ObjectDisposedException) { }
                catch (AuthenticationException) { reason = "安全连接失败，请检查手机应用"; retry = false; }
                catch (CryptographicException) { reason = "无法读取证书或保护本机配对信息"; retry = false; }
                catch (OperationCanceledException) { }
                finally
                {
                    lock (gate)
                    {
                        active = null;
                        Action<int> buttons = Buttons;
                        if (buttons != null) buttons(0);
                    }
                }

                lock (gate)
                {
                    if (current != r) continue;
                    // Never silently replace a comparison that the user is looking at.
                    if (!retry || r.Comparing)
                    {
                        current = null;
                        Notify("error", reason);
                    }
                    else
                    {
                        Notify("retry", reason);
                        if (current == r) Monitor.Wait(gate, 2000);
                    }
                }
            }
        }

        void Check(Request r)
        {
            if (r != current) throw new OperationCanceledException();
        }

        void Receive(Request r, Identity identity)
        {
            using (Socket tcp = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp))
            {
                lock (gate) { Check(r); active = tcp; }
                // A peer that trickles parts of a TLS record must not keep a mouse
                // button held forever. Reset this deadline only on complete lines.
                int expires = unchecked(Environment.TickCount + NormalTimeout);
                using (Timer timer = new Timer(delegate
                {
                    if (unchecked(Environment.TickCount - Volatile.Read(ref expires)) >= 0) tcp.Close(0);
                }, null, 100, 100))
                {
                    tcp.NoDelay = true;
#if PADCLIENT_TEST
                    IPAddress address = IPAddress.Loopback;
#else
                    IPAddress address = IPAddress.Parse(r.Address);
#endif
                    // An asynchronous connect can be cancelled by Socket.Close even
                    // while Windows is still resolving a local network neighbour.
                    tcp.EndConnect(tcp.BeginConnect(address, Port, null, null));
                    bool wrongCert = false;
                    string expectedPin = r.Pair ? null : identity.Pin;
                    using (SslStream tls = new SslStream(new NetworkStream(tcp, false), false,
                        (sender, cert, chain, errors) =>
                        {
                            wrongCert = cert == null || (expectedPin != null && Pin(cert.GetRawCertData()) != expectedPin);
                            return !wrongCert;
                        }))
                    {
                        try { tls.AuthenticateAsClient("lanpad.local", null, SslProtocols.Tls12, false); }
                        catch (AuthenticationException) { if (!wrongCert) throw; }
                        if (wrongCert || tls.RemoteCertificate == null)
                            throw new Stop("手机证书不匹配，请核对地址后重新配对");
                        byte[] der = tls.RemoteCertificate.GetRawCertData();
                        string pin = Pin(der);
                        if (expectedPin != null && pin != expectedPin)
                            throw new Stop("手机证书不匹配，请核对地址后重新配对");
                        expectedPin = pin;

                        Lines io = new Lines(tls);
                        string secret;
                        if (r.Pair)
                        {
                            byte[] challenge = new byte[32];
                            using (RandomNumberGenerator rng = RandomNumberGenerator.Create()) rng.GetBytes(challenge);
                            io.Send("PAIR " + Convert.ToBase64String(challenge));
                            io.Expect("CHECK");
                            int end = unchecked(Environment.TickCount + PairTimeout);
                            Volatile.Write(ref expires, end);
                            Compare(r, Code(der, challenge), tcp, io, end);
                            io.Send("OK");
                            string line = io.Read();
                            if (!line.StartsWith("KEY ", StringComparison.Ordinal) || !ValidKey(line.Substring(4)))
                                throw new Stop("手机返回的配对信息无效");
                            secret = line.Substring(4);
                            Volatile.Write(ref expires, unchecked(Environment.TickCount + NormalTimeout));
                            io.Send("READY");
                        }
                        else
                        {
                            secret = identity.Secret;
                            io.Send("AUTH " + secret);
                        }
                        io.Expect("CONNECTED");
                        lock (gate)
                        {
                            Check(r);
                            if (r.Pair || identity.Address != r.Address)
                                Save(new Identity { Address = r.Address, Pin = pin, Secret = secret });
                            r.Pair = r.Comparing = false;
                            Notify("connected", r.Address);
                        }

                        while (true)
                        {
                            Volatile.Write(ref expires, unchecked(Environment.TickCount + NormalTimeout));
                            string line = io.Read();
                            if (line == "H") { io.Send("H"); continue; }
                            lock (gate) { Check(r); Dispatch(line); }
                        }
                    }
                }
            }
        }

        void Compare(Request r, string code, Socket tcp, Lines io, int end)
        {
            lock (gate)
            {
                Check(r);
                r.Comparing = true;
                Notify("pairing", code);
            }
            while (true)
            {
                lock (gate)
                {
                    Check(r);
                    if (unchecked(Environment.TickCount - end) >= 0) throw new Stop("配对已超时，请重试");
                    if (r.Approved) return;
                    Monitor.Wait(gate, 100);
                    Check(r);
                }
                // Report a rejection on the phone without waiting for PC confirmation.
                if (io.Buffered || tcp.Poll(0, SelectMode.SelectRead))
                {
                    io.Read();
                    throw new Stop("配对流程异常，请重试");
                }
            }
        }

        void Dispatch(string line)
        {
            if (line.Length == 3 && line[0] == 'B' && line[1] == ' ' && line[2] >= '0' && line[2] <= '7')
            {
                Action<int> buttons = Buttons;
                if (buttons != null) buttons(line[2] - '0');
                return;
            }
            string[] fields = line.Split(' ');
            int x, y;
            if (fields.Length != 3 || (fields[0] != "M" && fields[0] != "S") ||
                !int.TryParse(fields[1], NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture, out x) ||
                !int.TryParse(fields[2], NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture, out y) ||
                x < -32767 || x > 32767 || y < -32767 || y > 32767)
                throw new Stop("收到了无效的触控指令，已断开");
            Action<int, int> action = fields[0] == "M" ? Move : Scroll;
            if (action != null) action(x, y);
        }

        sealed class Lines
        {
            readonly Stream stream;
            readonly byte[] buffer = new byte[2048], line = new byte[128];
            int offset, count;
            public Lines(Stream stream) { this.stream = stream; }
            public bool Buffered { get { return offset < count; } }

            public void Send(string text)
            {
                byte[] bytes = Encoding.ASCII.GetBytes(text + "\n");
                stream.Write(bytes, 0, bytes.Length);
            }

            public string Read()
            {
                int n = 0;
                while (true)
                {
                    if (!Buffered)
                    {
                        count = stream.Read(buffer, 0, buffer.Length);
                        offset = 0;
                        if (count == 0) throw new EndOfStreamException();
                    }
                    byte b = buffer[offset++];
                    if (b == 10) break;
                    if (b < 32 || b > 126 || n == line.Length) throw new Stop("数据格式异常，已断开");
                    line[n++] = b;
                }
                string text = Encoding.ASCII.GetString(line, 0, n);
                if (text == "DENIED") throw new Stop("手机拒绝了连接，请核对设备并重新配对");
                if (text == "BUSY") throw new IOException();
                return text;
            }

            public void Expect(string text)
            {
                if (Read() != text) throw new Stop("协议不匹配，请检查两端应用版本");
            }
        }

        static string Pin(byte[] der)
        {
            using (SHA256 hash = SHA256.Create()) return Convert.ToBase64String(hash.ComputeHash(der));
        }

        static string Code(byte[] der, byte[] challenge)
        {
            byte[] input = new byte[der.Length + challenge.Length];
            der.CopyTo(input, 0);
            challenge.CopyTo(input, der.Length);
            byte[] hash;
            using (SHA256 sha = SHA256.Create()) hash = sha.ComputeHash(input);
            uint value = (uint)hash[0] << 24 | (uint)hash[1] << 16 | (uint)hash[2] << 8 | hash[3];
            return (value % 100000000).ToString("D8", CultureInfo.InvariantCulture);
        }

        static bool ValidKey(string value)
        {
            if (value.Length != 44) return false;
            try { return Convert.FromBase64String(value).Length == 32; }
            catch (FormatException) { return false; }
        }

        Identity Load()
        {
            try
            {
                if (!File.Exists(file) || new FileInfo(file).Length > 8192) return null;
                byte[] bytes = ProtectedData.Unprotect(File.ReadAllBytes(file), null, DataProtectionScope.CurrentUser);
                string[] values = Encoding.ASCII.GetString(bytes).Split('\n');
                if (values.Length == 3 && PrivateAddress(values[0]) && ValidKey(values[1]) && ValidKey(values[2]))
                    return new Identity { Address = values[0], Pin = values[1], Secret = values[2] };
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            catch (CryptographicException) { }
            return null;
        }

        void Save(Identity id)
        {
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(file));
                byte[] bytes = Encoding.ASCII.GetBytes(id.Address + "\n" + id.Pin + "\n" + id.Secret);
                File.WriteAllBytes(file + ".tmp", ProtectedData.Protect(bytes, null, DataProtectionScope.CurrentUser));
                if (File.Exists(file)) File.Replace(file + ".tmp", file, null);
                else File.Move(file + ".tmp", file);
                saved = id;
            }
            catch (IOException) { throw new Stop("无法保存配对信息，请检查本机存储"); }
            catch (UnauthorizedAccessException) { throw new Stop("无法写入本机配对文件"); }
        }
    }
}
