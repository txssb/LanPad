package cn.lanpad.touch;

import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Date;
import java.util.concurrent.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

/** The phone only listens while the pad is visible. One paired controller at a time. */
final class PadServer extends Thread {
    static final int PORT = 39761;
    static final String SAVED = "pairedClient";
    interface Listener {
        void state(PadServer server, String state, String peer, String code);
    }

    private static final String ALIAS = "lanpad_tls_2";
    private final Listener listener;
    private final InetAddress local;
    private final SharedPreferences prefs;
    private final SecureRandom random = new SecureRandom();
    private volatile boolean stopped;
    private volatile ServerSocket server;
    private volatile Socket current;
    private volatile BlockingQueue<String> events;
    private volatile BlockingQueue<Boolean> consent;
    private byte[] certificate;
    private byte[] invitation;
    private long expires;
    private String peer = "";

    // Only the local, authorized setup tool can request a fresh invitation. This
    // never returns an existing pairing. Commit only after a pinned WLAN session.
    synchronized String invite() throws IOException {
        if (stopped || current != null || certificate == null || prefs.contains(SAVED))
            throw new IOException("Open the unpaired pad first");
        try {
            byte[] pin = MessageDigest.getInstance("SHA-256").digest(certificate);
            invitation = new byte[32];
            random.nextBytes(invitation);
            expires = SystemClock.elapsedRealtime() + 20000;
            return local.getHostAddress() + " " + Base64.encodeToString(pin,Base64.NO_WRAP)
                    + " " + Base64.encodeToString(invitation,Base64.NO_WRAP);
        } catch (GeneralSecurityException e) { throw new IOException(e); }
    }

    private synchronized boolean acceptInvitation(byte[] proof) {
        if (stopped || invitation == null || SystemClock.elapsedRealtime() > expires ||
                !MessageDigest.isEqual(proof, invitation)) return false;
        invitation = null;
        return true;
    }

    private boolean save(String token) {
        synchronized (prefs) {
            return !stopped && !prefs.contains(SAVED) && prefs.edit().putString(SAVED,token).commit();
        }
    }

    PadServer(InetAddress local, SharedPreferences prefs, Listener listener) {
        super("LanPad-WiFi");
        this.local = local;
        this.prefs = prefs;
        this.listener = listener;
    }

    void decide(boolean allow) {
        BlockingQueue<Boolean> q = consent;
        if (q != null) {
            q.offer(allow);
            if (!allow) close(current);
        }
    }

    void send(String event) {
        BlockingQueue<String> q = events;
        // Never silently drop a release or let a stalled socket block the UI.
        if (q != null && !q.offer(event)) close(current);
    }

    void shutdown() {
        stopped = true;
        interrupt();
        close(server);
        close(current);
    }

    private static void close(Closeable c) {
        if (c != null) try { c.close(); } catch (IOException ignored) {}
    }

    private void report(String state, String code) {
        if (!stopped) listener.state(this, state, peer, code);
    }

    @Override public void run() {
        try {
            SSLContext tls = createTls();
            try (ServerSocket listening = new ServerSocket()) {
                server = listening;
                if (stopped) return;
                listening.setReuseAddress(true);
                listening.bind(new InetSocketAddress(local, PORT), 2);
                while (!stopped) {
                    peer = "";
                    report("waiting", "");
                    try (Socket raw = listening.accept()) {
                        current = raw;
                        if (stopped) return;
                        InetAddress remote = raw.getInetAddress();
                        if (!remote.isSiteLocalAddress()) continue;
                        peer = remote.getHostAddress();
                        raw.setTcpNoDelay(true);
                        raw.setSoTimeout(5000);
                        try (SSLSocket socket = (SSLSocket) tls.getSocketFactory()
                                .createSocket(raw, peer, raw.getPort(), true)) {
                            socket.setUseClientMode(false);
                            socket.setEnabledProtocols(new String[]{"TLSv1.2"});
                            socket.setSoTimeout(5000);
                            socket.startHandshake();
                            session(socket, raw);
                        }
                    } catch (IOException | IllegalArgumentException disconnected) {
                        // A malformed request or network loss ends just this session.
                        if (listening.isClosed()) return;
                    } finally {
                        consent = null;
                        events = null;
                        current = null;
                    }
                }
            }
        } catch (InterruptedException shutdown) {
            interrupt();
        } catch (Exception e) {
            if (!stopped) {
                Log.e("LanPad", "Unable to listen", e);
                report("failed", "");
            }
        }
    }

    private void session(SSLSocket socket, Socket raw) throws Exception {
        InputStream in = new BufferedInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();
        String hello = read(in);
        String saved = prefs.getString(SAVED, null);
        if (hello.startsWith("PAIR ") && saved == null) {
            byte[] nonce = decode(hello.substring(5));
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(certificate);
            byte[] digest = sha.digest(nonce);
            long number = 0;
            for (int i = 0; i < 4; i++) number = (number << 8) | (digest[i] & 255);
            String code = String.format(java.util.Locale.ROOT, "%08d", number % 100000000L);
            BlockingQueue<Boolean> approvals = new ArrayBlockingQueue<>(1);
            consent = approvals;
            socket.setSoTimeout(61000);
            long start = SystemClock.elapsedRealtime();
            write(out, "CHECK");
            report("pairing", code);
            if (!"OK".equals(read(in)) ||
                    !Boolean.TRUE.equals(approvals.poll(Math.max(0, 61000 -
                        (SystemClock.elapsedRealtime()-start)), TimeUnit.MILLISECONDS))) {
                write(out, "DENIED");
                return;
            }
            consent = null;
            socket.setSoTimeout(5000);
            byte[] secret = new byte[32];
            random.nextBytes(secret);
            String token = Base64.encodeToString(secret, Base64.NO_WRAP);
            write(out, "KEY " + token);
            if (!"READY".equals(read(in)) || stopped) return;
            if (!save(token)) return;
        } else if (hello.startsWith("AUTH ")) {
            String token = hello.substring(5);
            byte[] proof = decode(token);
            boolean ok = saved != null ? MessageDigest.isEqual(decode(saved),proof)
                    : acceptInvitation(proof) && save(token);
            if (!ok) {
                write(out, "DENIED");
                return;
            }
        } else {
            write(out, "DENIED");
            return;
        }

        socket.setSoTimeout(5500);
        BlockingQueue<String> pending = new ArrayBlockingQueue<>(256);
        events = pending;
        write(out, "CONNECTED");
        report("online", "");
        Thread reader = new Thread(() -> {
            try {
                while (!stopped && "H".equals(read(in))) { /* heartbeat */ }
            } catch (IOException ignored) {
            } finally { close(raw); }
        }, "LanPad-watchdog");
        reader.setDaemon(true);
        reader.start();
        long heartbeat = 0;
        while (!stopped && !raw.isClosed()) {
            long now = SystemClock.elapsedRealtime();
            if (now >= heartbeat) {
                write(out, "H");
                heartbeat = now + 1000;
            }
            String event = pending.poll(heartbeat - now, TimeUnit.MILLISECONDS);
            if (event != null) write(out, event);
        }
    }

    private static byte[] decode(String text) throws IOException {
        if (text.length() != 44) throw new IOException("Bad length");
        byte[] bytes = Base64.decode(text, Base64.NO_WRAP);
        if (bytes.length != 32) throw new IOException("Bad credential");
        return bytes;
    }

    private static String read(InputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < 96; ++i) {
            int b = input.read();
            if (b == 10) return line.toString();
            if (b < 32 || b > 126) throw new IOException("Invalid input");
            line.append((char)b);
        }
        throw new IOException("Too long");
    }

    private static void write(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    // Keep the signing key non-exportable. Present only this app's certificate.
    private SSLContext createTls() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        synchronized (PadServer.class) {
            if (!ks.containsAlias(ALIAS)) {
                KeyPairGenerator g = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
                g.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    // Conscrypt supplies the TLS transcript digest to NONEwithECDSA.
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                                KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(new X500Principal("CN=LanPad"))
                    .setCertificateSerialNumber(BigInteger.ONE)
                    .setCertificateNotBefore(new Date(1577836800000L))
                    .setCertificateNotAfter(new Date(4102444800000L)).build());
                g.generateKeyPair();
            }
        }
        X509Certificate cert = (X509Certificate) ks.getCertificate(ALIAS);
        PrivateKey key = (PrivateKey) ks.getKey(ALIAS, null);
        certificate = cert.getEncoded();
        X509KeyManager manager = new X509ExtendedKeyManager() {
            public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
                return "EC".equals(type) ? ALIAS : null;
            }
            public String chooseEngineServerAlias(String type, Principal[] issuers, SSLEngine engine) {
                return chooseServerAlias(type, issuers, null);
            }
            public String[] getServerAliases(String type, Principal[] issuers) {
                return "EC".equals(type) ? new String[]{ALIAS} : null;
            }
            public String[] getClientAliases(String type, Principal[] issuers) { return null; }
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return null; }
            public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{cert} : null;
            }
            public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? key : null; }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{manager}, null, random);
        return context;
    }
}
