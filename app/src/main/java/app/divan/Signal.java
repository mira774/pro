package app.divan;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import javax.net.ssl.*;

/** Телефоны находят друг друга по коду через открытые MQTT-серверы. Сервер видит только шифр (AES-GCM, ключ из кода). */
public final class Signal {
    public interface Listener { void onMessage(String text); void onOnline(boolean online); }
    static String[] BROKERS = {"ssl://broker.emqx.io:8883", "ssl://broker.hivemq.com:8883"};
    private static final String ABC = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RND = new SecureRandom();

    private final Listener listener;
    private final String code;
    private volatile boolean closed;
    private SecretKeySpec key;
    private byte[] topic;
    private final List<Link> links = new ArrayList<>();
    private final Set<String> seen = Collections.newSetFromMap(new LinkedHashMap<String, Boolean>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) { return size() > 500; }
    });

    public static String newCode() { StringBuilder s = new StringBuilder(); for (int i = 0; i < 10; i++) s.append(ABC.charAt(RND.nextInt(ABC.length()))); return s.toString(); }
    public static String clean(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    public Signal(String code, Listener l) {
        this.code = clean(code); listener = l;
        thread(() -> {
            try {
                byte[] b = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(new PBEKeySpec(this.code.toCharArray(), "divan-phone-1".getBytes(StandardCharsets.UTF_8), 60000, 384)).getEncoded();
                key = new SecretKeySpec(b, 0, 32, "AES");
                StringBuilder t = new StringBuilder("divan/"); for (int i = 32; i < 48; i++) t.append(String.format("%02x", b[i]));
                topic = t.toString().getBytes(StandardCharsets.UTF_8);
            } catch (GeneralSecurityException e) { throw new RuntimeException(e); }
            synchronized (links) { for (String u : BROKERS) { Link k = new Link(URI.create(u)); links.add(k); thread(k::run); } }
        });
    }
    private static void thread(Runnable r) { Thread t = new Thread(r, "signal"); t.setDaemon(true); t.start(); }

    public void send(String text) {
        thread(() -> {
            if (key == null || closed) return;
            try {
                byte[] iv = new byte[12]; RND.nextBytes(iv);
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
                byte[] x = c.doFinal(text.getBytes(StandardCharsets.UTF_8)), out = Arrays.copyOf(iv, 12 + x.length);
                System.arraycopy(x, 0, out, 12, x.length);
                synchronized (seen) { seen.add(Arrays.toString(iv)); }   // своё сообщение вернётся эхом, его пропускаем
                List<Link> all; synchronized (links) { all = new ArrayList<>(links); }
                for (Link k : all) k.publish(out);
            } catch (GeneralSecurityException ignored) { }
        });
    }
    private void receive(byte[] m) {
        if (closed || m.length < 29) return;
        byte[] iv = Arrays.copyOf(m, 12);
        String text;
        try { Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv)); text = new String(c.doFinal(m, 12, m.length - 12), StandardCharsets.UTF_8); }
        catch (GeneralSecurityException e) { return; }
        synchronized (seen) { if (!seen.add(Arrays.toString(iv))) return; }
        listener.onMessage(text);
    }
    private void online() { boolean on = false; synchronized (links) { for (Link k : links) on |= k.up; } if (!closed) listener.onOnline(on); }
    public void close() { closed = true; thread(() -> { synchronized (links) { for (Link k : links) k.kill(); } }); }

    private final class Link {
        final URI uri; volatile boolean up; volatile Socket sock; OutputStream out;
        Link(URI u) { uri = u; }
        void run() {
            while (!closed) {
                try { session(); } catch (Exception ignored) { }
                kill(); if (up) { up = false; online(); }
                try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
            }
        }
        void kill() { try { if (sock != null) sock.close(); } catch (IOException ignored) { } }
        void session() throws Exception {
            Socket raw = new Socket(); sock = raw; raw.connect(new InetSocketAddress(uri.getHost(), uri.getPort()), 10000);
            if (uri.getScheme().equals("ssl")) {
                SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, uri.getHost(), uri.getPort(), true);
                SSLParameters p = s.getSSLParameters(); p.setEndpointIdentificationAlgorithm("HTTPS"); s.setSSLParameters(p); sock = s; s.startHandshake();
            }
            sock.setSoTimeout(20000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
            synchronized (this) { out = sock.getOutputStream(); }
            ByteArrayOutputStream b = new ByteArrayOutputStream(); DataOutputStream d = new DataOutputStream(b);
            d.writeUTF("MQTT"); d.write(4); d.write(2); d.writeShort(45); d.writeUTF("divan" + Long.toHexString(RND.nextLong()));
            packet(0x10, b.toByteArray());
            b.reset(); d.writeShort(1); d.writeShort(topic.length); d.write(topic); d.write(0); byte[] sub = b.toByteArray();
            while (!closed) {
                int h;
                try { h = in.read(); } catch (SocketTimeoutException e) { if (!up) throw e; packet(0xC0, new byte[0]); h = in.read(); }
                if (h < 0) throw new EOFException();
                int len = 0, sh = 0, x; do { x = in.readUnsignedByte(); len |= (x & 127) << sh; sh += 7; } while ((x & 128) != 0 && sh < 28);
                if (len > 200000) throw new IOException("size");
                byte[] p = new byte[len]; in.readFully(p);
                if (h >> 4 == 2) { if (p[1] != 0) throw new IOException("refused"); packet(0x82, sub); }
                if (h >> 4 == 9) { up = true; online(); }
                if (h >> 4 == 3) { int t = ((p[0] & 255) << 8 | p[1] & 255) + 2 + ((h & 6) != 0 ? 2 : 0); receive(Arrays.copyOfRange(p, t, len)); }
            }
        }
        void publish(byte[] m) {
            if (!up) return;
            byte[] p = new byte[2 + topic.length + m.length]; p[0] = (byte) (topic.length >> 8); p[1] = (byte) topic.length;
            System.arraycopy(topic, 0, p, 2, topic.length); System.arraycopy(m, 0, p, 2 + topic.length, m.length);
            try { packet(0x30, p); } catch (IOException e) { kill(); }
        }
        synchronized void packet(int type, byte[] body) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream(); b.write(type); int n = body.length;
            do { int x = n & 127; n >>= 7; b.write(n > 0 ? x | 128 : x); } while (n > 0);
            b.write(body); out.write(b.toByteArray()); out.flush();
        }
    }
}
