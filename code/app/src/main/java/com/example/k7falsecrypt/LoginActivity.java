package com.example.k7falsecrypt;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import java.io.InputStream;
import java.util.zip.CRC32;

public class LoginActivity extends AppCompatActivity {
    private static volatile Object DUMMY;
    private static void sclear(byte[] data) {
        if (data == null) return;
        java.util.Arrays.fill(data, (byte) 0);
        DUMMY = data;
    }
    public static void ClearDummy() {
        DUMMY = null;
    }

    private EditText editServerAddress;
    private EditText editId;
    private EditText editPassword;
    private TextView textMessage;
    private TextView textKeyfile;

    private byte[] kfData; // keyfile bytes (masked)
    private Bencrypt.Masker mask;
    private byte[] salt;
    private boolean fetched = false;

    private ActivityResultLauncher<Intent> keyfileLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.view_login);
        mask = Bencrypt.Masker.GetMasker();

        editServerAddress = findViewById(R.id.edit_server_address);
        editId = findViewById(R.id.edit_id);
        editPassword = findViewById(R.id.edit_password);
        textMessage = findViewById(R.id.text_message);
        textKeyfile = findViewById(R.id.text_keyfile);
        Button btnFetch = findViewById(R.id.btn_fetch);
        Button btnLogin = findViewById(R.id.btn_login);
        Button btnSelect = findViewById(R.id.btn_select);

        // load config
        loadConfig();

        // keyfile picker
        keyfileLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            onKeyfileSelected(uri);
                        }
                    }
                }
        );

        btnSelect.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            keyfileLauncher.launch(intent);
        });

        btnFetch.setOnClickListener(v -> doFetch());
        btnLogin.setOnClickListener(v -> doLogin());
    }

    // ===== config.txt =====
    private void loadConfig() {
        try {
            IO1.VFile configVFile = IO1.GetLocal(this, "config.txt");
            if (configVFile.Exists(this)) {
                try (java.io.InputStream is = configVFile.OpenReader(this)) {
                    byte[] data = is.readAllBytes();
                    String content = new String(data, java.nio.charset.StandardCharsets.UTF_8);
                    String[] lines = content.split("\n", -1);
                    if (lines.length >= 1) editServerAddress.setText(lines[0].trim());
                    if (lines.length >= 2) editId.setText(lines[1].trim());
                }
            }
        } catch (Exception ignored) {}
    }

    private void saveConfig() {
        try {
            IO1.VFile configVFile = IO1.GetLocal(this, "config.txt");
            String content = editServerAddress.getText().toString().trim() + "\n"
                    + editId.getText().toString().trim() + "\n";
            try (java.io.OutputStream os = configVFile.OpenWriter(this, false)) {
                os.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    // ===== keyfile =====
    private void onKeyfileSelected(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            byte[] buf = new byte[4096];
            int totalRead = 0;
            int r;
            while (totalRead < 4096 && (r = is.read(buf, totalRead, 4096 - totalRead)) != -1) {
                totalRead += r;
            }
            byte[] raw = new byte[totalRead];
            System.arraycopy(buf, 0, raw, 0, totalRead);

            // compute CRC32
            CRC32 crc = new CRC32();
            crc.update(raw);
            long crcVal = crc.getValue();
            String crcHex = String.format("%02x%02x%02x%02x",
                    crcVal & 0xFF, (crcVal >> 8) & 0xFF,
                    (crcVal >> 16) & 0xFF, (crcVal >> 24) & 0xFF);

            // get filename
            String filename = "unknown";
            try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (nameIndex != -1) {
                        filename = cursor.getString(nameIndex);
                    }
                }
            }
            if ("unknown".equals(filename)) {
                String path = uri.getLastPathSegment();
                if (path != null) {
                    int sep = path.lastIndexOf('/');
                    if (sep >= 0) filename = path.substring(sep + 1);
                    else filename = path;
                    // remove "primary:" prefix if present
                    int colon = filename.lastIndexOf(':');
                    if (colon >= 0) filename = filename.substring(colon + 1);
                }
            }

            // mask and store
            kfData = mask.XOR(raw);

            // display [sizeB CRC32] filename
            String label = "[" + raw.length + "B " + crcHex + "] " + filename;
            textKeyfile.setText(label);
        } catch (Exception e) {
            textKeyfile.setText("Keyfile error: " + e.getMessage());
        }
    }

    // ===== fetch =====
    private void doFetch() {
        String server = editServerAddress.getText().toString().trim();
        String username = editId.getText().toString().trim();
        if (server.isEmpty()) {
            Toast.makeText(this, "Enter server address", Toast.LENGTH_SHORT).show();
            return;
        }
        if (username.isEmpty()) username = "root";

        textMessage.setText("Status: Fetching...");
        fetched = false;
        salt = null;

        final String uname = username;
        new Thread(() -> {
            try {
                IO1.VFile tempVFile = IO1.GetLocal(this, "account.temp");
                FalseCrypt.PEVFS.ViewResult vr = Core.GetAccFile(this, server, uname, tempVFile);
                salt = vr.Salt;
                fetched = true;
                runOnUiThread(() -> textMessage.setText("Msg: " + vr.Msg));
            } catch (Exception e) {
                runOnUiThread(() -> textMessage.setText("Fetch error: " + e.getMessage()));
            }
        }).start();
    }

    // ===== login =====
    private void doLogin() {
        if (!fetched || salt == null) {
            Toast.makeText(this, "Fetch account first", Toast.LENGTH_SHORT).show();
            return;
        }

        String pwStr = editPassword.getText().toString();
        editPassword.setText("");
        byte[] pw = Bencode.NormPW(pwStr);
        byte[] kf = null;
        if (kfData != null && kfData.length > 0) {
            kf = mask.XOR(kfData);
        }
        textMessage.setText("Status: Logging in...");
        final byte[] finalKf = kf;

        new Thread(() -> {
            try {
                IO1.VFile tempVFile = IO1.GetLocal(this, "account.temp");
                byte[][] hkeyOut = new byte[1][];
                FalseCrypt.PEVFS pevfs = Core.LoginAccFile(this, tempVFile, pw, finalKf, hkeyOut);

                // delete account.temp, save config
                tempVFile.Delete(this);
                runOnUiThread(this::saveConfig);

                // create IO and scheduler
                String server = editServerAddress.getText().toString().trim();
                ClientIO cio = new ClientIO(server);
                Core.Scheduler sched = new Core.Scheduler();
                sched.Init(pevfs, cio, hkeyOut[0]);

                // store in app singleton
                FCApp app = (FCApp) getApplication();
                app.setScheduler(sched);

                // clear and switch to ListActivity
                sclear(pw);
                sclear(finalKf);
                runOnUiThread(() -> {
                    Intent intent = new Intent(LoginActivity.this, ListActivity.class);
                    startActivity(intent);
                    finish();
                });
            } catch (Exception e) {
                sclear(pw);
                sclear(finalKf);
                runOnUiThread(() -> textMessage.setText("Error: " + e.toString()));
            }
        }).start();
    }
}
