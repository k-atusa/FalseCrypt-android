package com.example.k7falsecrypt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Core logic for FalseCrypt Android (read-only).
 * Ported from desktop core.go + shell.go (readonly parts only).
 */
public class Core {
    // ===== constants =====
    public static final byte FC_KEYSIZE = 32;
    public static final long CHUNKSIZE = 64L * 1048576L;
    public static final long LIMIT_VIEW = 16L * 1048576L;

    private static volatile Object DUMMY;
    private static void sclear(byte[] data) {
        if (data == null) return;
        Arrays.fill(data, (byte) 0);
        DUMMY = data;
    }
    public static void ClearDummy() {
        DUMMY = null;
    }

    // ===== key derivation =====
    public static byte[] MkHkey(byte[] salt, byte[] pw, byte[] kf) {
        byte[] buf = new byte[pw.length + (kf != null ? kf.length : 0)];
        System.arraycopy(pw, 0, buf, 0, pw.length);
        if (kf != null && kf.length > 0) {
            System.arraycopy(kf, 0, buf, pw.length, kf.length);
        }
        Bencrypt.HashMaster hm = new Bencrypt.HashMaster("arg2st");
        byte[][] result = hm.KDF(buf, salt);
        sclear(buf);
        return result[1]; // hkey
    }

    // ===== account file operations =====
    /**
     * Download account file from server to tempFile.
     * Returns ViewResult (msg, salt).
     */
    public static FalseCrypt.PEVFS.ViewResult GetAccFile(android.content.Context context, String serverUrl, String username, IO1.VFile tempVFile) throws Exception {
        ClientIO cio = new ClientIO(serverUrl);
        try (OutputStream fos = tempVFile.OpenWriter(context, false)) {
            cio.GetAccount(username, fos);
        }
        try (java.io.InputStream fis = tempVFile.OpenReader(context)) {
            FalseCrypt.PEVFS pevfs = new FalseCrypt.PEVFS();
            pevfs.Init(new FalseCrypt.VUser(), new FalseCrypt.VFile(), null,
                    FalseCrypt.SL_TOPSECRET, FC_KEYSIZE);
            return pevfs.View(fis);
        }
    }

    /**
     * Login with account file. Returns initialized PEVFS.
     * hkey is returned via the hkeyOut array (index 0).
     */
    public static FalseCrypt.PEVFS LoginAccFile(android.content.Context context, IO1.VFile tempVFile, byte[] pw, byte[] kf, byte[][] hkeyOut) throws Exception {
        // first pass: view to get salt
        byte[] salt;
        try (java.io.InputStream fis = tempVFile.OpenReader(context)) {
            FalseCrypt.PEVFS pv = new FalseCrypt.PEVFS();
            pv.Init(new FalseCrypt.VUser(), new FalseCrypt.VFile(), null,
                    FalseCrypt.SL_TOPSECRET, FC_KEYSIZE);
            FalseCrypt.PEVFS.ViewResult vr = pv.View(fis);
            salt = vr.Salt;
        }

        // derive hkey
        byte[] hkey = MkHkey(salt, pw, kf);

        // second pass: unpack
        FalseCrypt.PEVFS pevfs = new FalseCrypt.PEVFS();
        pevfs.Init(new FalseCrypt.VUser(), new FalseCrypt.VFile(), null, FalseCrypt.SL_TOPSECRET, FC_KEYSIZE);
        try (java.io.InputStream fis = tempVFile.OpenReader(context)) {
            pevfs.Unpack(hkey, fis);
        }
        if (hkeyOut != null && hkeyOut.length > 0) {
            hkeyOut[0] = hkey;
        } else {
            sclear(hkey);
        }
        return pevfs;
    }

    // ===== Scheduler (read-only) =====
    public static class Scheduler {
        public FalseCrypt.PEVFS FS;
        public FalseCrypt.VirtualIO Vio;
        public Bencrypt.Masker Mask;

        public FalseCrypt.VFile Cwd;
        public List<String> CwdPath;
        public byte[] Hkey; // masked

        public void Init(FalseCrypt.PEVFS fs, FalseCrypt.VirtualIO vio, byte[] hkey) {
            this.FS = fs;
            this.Vio = vio;
            this.Mask = Bencrypt.Masker.GetMasker();
            this.Hkey = this.Mask.XOR(hkey);

            this.Cwd = this.FS.Root;
            this.CwdPath = new ArrayList<>();
            FalseCrypt.VMeta rootMeta = this.FS.Meta.get(this.FS.Root.GetUID());
            this.CwdPath.add(rootMeta != null ? rootMeta.Name : "");
        }

        // ----- navigation -----
        public void Cd(String name) {
            Bencrypt.ClearDummy();
            Opsec.ClearDummy();
            FalseCrypt.ClearDummy();
            LoginActivity.ClearDummy();
            Core.ClearDummy();

            for (int i = 0; i < Cwd.Children.size(); i++) {
                FalseCrypt.VFile child = Cwd.Children.get(i);
                if (child.GetFlag(FalseCrypt.FLAG_DIR)) {
                    FalseCrypt.VMeta meta = FS.Meta.get(child.GetUID());
                    if (meta != null && meta.Name.equals(name)) {
                        Cwd = child;
                        CwdPath.add(name);
                        return;
                    }
                }
            }
        }

        public boolean Back() {
            if (CwdPath.size() <= 1) return false;

            // navigate from root using CwdPath[1..n-2]
            FalseCrypt.VFile node = FS.Root;
            for (int i = 1; i < CwdPath.size() - 1; i++) {
                String part = CwdPath.get(i);
                boolean found = false;
                for (FalseCrypt.VFile child : node.Children) {
                    if (child.GetFlag(FalseCrypt.FLAG_DIR)) {
                        FalseCrypt.VMeta m = FS.Meta.get(child.GetUID());
                        if (m != null && m.Name.equals(part)) {
                            node = child;
                            found = true;
                            break;
                        }
                    }
                }
                if (!found) return false;
            }
            Cwd = node;
            CwdPath.remove(CwdPath.size() - 1);
            return true;
        }

        public String getPathString() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < CwdPath.size(); i++) {
                sb.append(CwdPath.get(i));
                sb.append("/");
            }
            return sb.toString();
        }

        // ----- listing -----
        public static class LsItem {
            public String name;
            public long size;
            public long edTime;
            public byte secLvl;
            public boolean isDir;
            public boolean userA;
            public boolean userB;
            public boolean isEmpty;
            public boolean isCompress;
            public long uid;
            public long encSize;
        }

        public List<LsItem> Ls() {
            List<LsItem> items = new ArrayList<>();
            for (int i = 0; i < Cwd.Children.size(); i++) {
                FalseCrypt.VFile child = Cwd.Children.get(i);
                FalseCrypt.VMeta meta = FS.Meta.get(child.GetUID());
                if (meta == null) continue;

                LsItem item = new LsItem();
                item.name = meta.Name;
                item.size = meta.Size;
                item.edTime = meta.EdTime;
                item.secLvl = child.GetSL();
                item.isDir = child.GetFlag(FalseCrypt.FLAG_DIR);
                item.userA = child.GetFlag(FalseCrypt.FLAG_USER_A);
                item.userB = child.GetFlag(FalseCrypt.FLAG_USER_B);
                item.isEmpty = child.GetFlag(FalseCrypt.FLAG_EMPTY) || meta.Size == 0;
                item.isCompress = child.GetFlag(FalseCrypt.FLAG_COMPRESS);
                item.uid = child.GetUID();
                item.encSize = meta.EncSize;
                items.add(item);
            }

            // sort: dir first, then alphabetical (case-insensitive)
            Collections.sort(items, new Comparator<LsItem>() {
                @Override
                public int compare(LsItem a, LsItem b) {
                    if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
                    int cmp = a.name.toLowerCase().compareTo(b.name.toLowerCase());
                    if (cmp != 0) return cmp;
                    return a.name.compareTo(b.name);
                }
            });
            return items;
        }

        // ----- file view (in-memory, <= LIMIT_VIEW) -----
        public byte[] CatAssist(LsItem item) throws Exception {
            if (item.isDir) return null;
            if (item.isEmpty) return new byte[0];
            if (item.size > LIMIT_VIEW || item.encSize > CHUNKSIZE) return null;

            // get file key
            FalseCrypt.VMeta meta = FS.Meta.get(item.uid);
            if (meta == null) return null;
            byte[] rawKey = FS.Mask.XOR(java.util.Arrays.copyOf(meta.Key, FC_KEYSIZE));
            if (rawKey == null) return null;

            try {
                // read single chunk
                byte[] cid = FS.Account.GetCID(item.uid, 0);
                byte[] chunkData = Vio.ReadChunk(cid);

                // decrypt
                Bencrypt.SymMaster sm = new Bencrypt.SymMaster("gcmx1", rawKey);
                ByteArrayInputStream bais = new ByteArrayInputStream(chunkData);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                sm.DeFile(bais, item.encSize, baos);
                byte[] decrypted = baos.toByteArray();

                // decompress if needed
                if (item.isCompress) {
                    return FalseCrypt.Decompress(decrypted);
                }
                return decrypted;
            } finally {
                sclear(rawKey);
            }
        }

        // ----- file download (multi-chunk, to chunk.temp then decrypt) -----
        /**
         * Download all encrypted chunks to chunkTemp file.
         * Returns total encrypted bytes written.
         */
        public long DownloadChunks(android.content.Context context, LsItem item, IO1.VFile chunkTempVFile, ProgressCallback cb) throws Exception {
            if (item.isDir || item.isEmpty) return 0;
            long encSizeWithPad = item.encSize + Opsec.PadLen(item.encSize);
            long remaining = encSizeWithPad;
            int chunkIdx = 0;
            long written = 0;

            try (OutputStream fos = chunkTempVFile.OpenWriter(context, false)) {
                while (remaining > 0) {
                    byte[] cid = FS.Account.GetCID(item.uid, chunkIdx);
                    byte[] chunkData = Vio.ReadChunk(cid);
                    fos.write(chunkData);
                    written += chunkData.length;
                    remaining -= chunkData.length;
                    chunkIdx++;
                    if (cb != null && encSizeWithPad > 0) {
                        cb.onProgress((double) written / encSizeWithPad);
                    }
                }
            }
            return written;
        }

        /**
         * Decrypt chunk.temp and write plaintext to output.
         */
        public void DecryptToOutput(android.content.Context context, LsItem item, IO1.VFile chunkTempVFile, OutputStream output) throws Exception {
            FalseCrypt.VMeta meta = FS.Meta.get(item.uid);
            if (meta == null) throw new IOException("Metadata not found for UID " + item.uid);
            byte[] rawKey = FS.Mask.XOR(java.util.Arrays.copyOf(meta.Key, FC_KEYSIZE));
            if (rawKey == null) throw new IOException("Failed to unmask key");

            try {
                Bencrypt.SymMaster sm = new Bencrypt.SymMaster("gcmx1", rawKey);
                if (item.isCompress) {
                    // decrypt to memory, then decompress
                    try (java.io.InputStream fis = chunkTempVFile.OpenReader(context);
                         ByteArrayOutputStream decBuf = new ByteArrayOutputStream()) {
                        sm.DeFile(fis, item.encSize, decBuf);
                        byte[] decompressed = FalseCrypt.Decompress(decBuf.toByteArray());
                        output.write(decompressed);
                    }
                } else {
                    // streaming decrypt
                    try (java.io.InputStream fis = chunkTempVFile.OpenReader(context)) {
                        sm.DeFile(fis, item.encSize, output);
                    }
                }
            } finally {
                sclear(rawKey);
            }
        }

        public interface ProgressCallback {
            void onProgress(double percent);
        }
    }

    // ===== helpers =====
    public static String formatSize(long b) {
        if (b >= 1073741824L) return String.format("%.1f GiB", (double) b / 1073741824L);
        if (b >= 1048576L) return String.format("%.1f MiB", (double) b / 1048576L);
        if (b >= 1024L) return String.format("%.1f KiB", (double) b / 1024L);
        return b + " B";
    }

    public static String formatTime(long ts) {
        if (ts == 0) return "-";
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault());
        return sdf.format(new java.util.Date(ts * 1000));
    }

    public static String slName(byte sl) {
        switch (sl) {
            case FalseCrypt.SL_TOPSECRET: return "TS";
            case FalseCrypt.SL_SECRET: return "S";
            case FalseCrypt.SL_CONFIDENTIAL: return "CF";
            default: return "CT";
        }
    }

    public static boolean isImageExt(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp")
                || lower.endsWith(".gif") || lower.endsWith(".bmp");
    }
}
