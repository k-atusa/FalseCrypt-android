package com.example.k7falsecrypt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Remote server IO for FalseCrypt (read-only).
 * Only GetAccount and ReadChunk are implemented.
 */
public class ClientIO extends FalseCrypt.VirtualIO {
    private final String serverURL;

    public ClientIO(String ip) {
        if (!ip.startsWith("http://") && !ip.startsWith("https://")) {
            ip = "http://" + ip;
        }
        if (ip.endsWith("/")) {
            ip = ip.substring(0, ip.length() - 1);
        }
        this.serverURL = ip;
    }

    @Override
    public void GetAccount(String username, OutputStream dst) throws IOException {
        IOException lastErr = null;
        for (int i = 0; i < 3; i++) {
            try {
                String u = serverURL + "/api/fc/getaccount?username=" + URLEncoder.encode(username, StandardCharsets.UTF_8.name());
                HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.setRequestMethod("GET");

                try {
                    int code = conn.getResponseCode();
                    if (code != 200) {
                        String body = readBody(conn);
                        throw new IOException("Error " + code + ": " + body);
                    }
                    try (InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[65536];
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            dst.write(buf, 0, len);
                        }
                    }
                    return; // success
                } finally {
                    conn.disconnect();
                }
            } catch (IOException e) {
                lastErr = e;
                try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
            }
        }
        throw lastErr;
    }

    @Override
    public byte[] ReadChunk(byte[] cid) throws IOException {
        IOException lastErr = null;
        for (int i = 0; i < 3; i++) {
            try {
                String u = serverURL + "/api/fc/readchunk?cid=" + bytesToHex(cid);
                HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.setRequestMethod("GET");

                try {
                    int code = conn.getResponseCode();
                    if (code != 200) {
                        String body = readBody(conn);
                        throw new IOException("Error " + code + ": " + body);
                    }
                    try (InputStream in = conn.getInputStream();
                         ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[65536];
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            baos.write(buf, 0, len);
                        }
                        return baos.toByteArray();
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (IOException e) {
                lastErr = e;
                try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
            }
        }
        throw lastErr;
    }

    @Override
    public void SetAccount(String username, InputStream src, long size) throws IOException {
        throw new UnsupportedOperationException("read-only mode");
    }

    @Override
    public void WriteChunk(byte[] cid, byte[] data) throws IOException {
        throw new UnsupportedOperationException("read-only mode");
    }

    @Override
    public void DelChunk(byte[] cid) throws IOException {
        throw new UnsupportedOperationException("read-only mode");
    }

    // ===== helpers =====
    private String readBody(HttpURLConnection conn) {
        try {
            InputStream es = conn.getErrorStream();
            if (es == null) return "";
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int len;
            while ((len = es.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            es.close();
            return baos.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "";
        }
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
