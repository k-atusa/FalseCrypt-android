package com.example.k7falsecrypt;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.card.MaterialCardView;

import java.util.List;

public class ListActivity extends AppCompatActivity {
    private Core.Scheduler sched;
    private LinearLayout listContainer;
    private TextView textCurrentPath;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.view_list);
        FCApp app = (FCApp) getApplication();
        sched = app.getScheduler();

        if (sched == null) {
            Toast.makeText(this, "Session expired", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        listContainer = findViewById(R.id.list_container);
        textCurrentPath = findViewById(R.id.text_current_path);
        Button btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> goBack());

        // handle system back button
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (!sched.Back()) {
                    finish();
                } else {
                    refreshList();
                }
            }
        });

        // request notification permission for download service
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }
        refreshList();
    }

    private void goBack() {
        if (sched.Back()) {
            refreshList();
        }
    }

    private void refreshList() {
        textCurrentPath.setText(sched.getPathString());
        listContainer.removeAllViews();
        List<Core.Scheduler.LsItem> items = sched.Ls();

        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("(empty)");
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, 64, 0, 0);
            empty.setTextColor(getColor(R.color.gray_600));
            listContainer.addView(empty);
            return;
        }

        for (Core.Scheduler.LsItem item : items) {
            listContainer.addView(createItemCard(item));
        }
    }

    private View createItemCard(Core.Scheduler.LsItem item) {
        // card
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dpToPx(8);
        card.setLayoutParams(cardLp);
        card.setCardBackgroundColor(resolveThemeColor(com.google.android.material.R.attr.colorSurfaceVariant));
        card.setRadius(dpToPx(12));
        card.setCardElevation(0);

        // inner layout
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12));

        // name
        TextView nameText = new TextView(this);
        nameText.setText((item.isDir ? "📁 " : "📄 ") + item.name);
        nameText.setTextSize(16);
        nameText.setTextColor(resolveThemeColor(com.google.android.material.R.attr.colorOnSurface));
        nameText.setTypeface(null, android.graphics.Typeface.BOLD);
        inner.addView(nameText);

        // info line
        StringBuilder info = new StringBuilder();
        info.append(Core.slName(item.secLvl));
        info.append("  |  ");
        info.append(Core.formatSize(item.size));
        info.append("  |  ");
        info.append(Core.formatTime(item.edTime));

        // user flags
        if (item.userA || item.userB) {
            info.append("\n");
            if (item.userA) info.append(sched.FS.Account.UserBitA).append("  ");
            if (item.userB) info.append(sched.FS.Account.UserBitB);
        }

        TextView infoText = new TextView(this);
        infoText.setText(info.toString());
        infoText.setTextSize(13);
        infoText.setTextColor(resolveThemeColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        inner.addView(infoText);
        card.addView(inner);

        // click handler
        card.setOnClickListener(v -> {
            if (item.isDir) {
                sched.Cd(item.name);
                refreshList();
            } else {
                showFileDialog(item);
            }
        });
        return card;
    }

    private void showFileDialog(Core.Scheduler.LsItem item) {
        boolean canView = (item.size <= Core.LIMIT_VIEW) && !item.isEmpty;
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(item.name);
        builder.setMessage(Core.slName(item.secLvl) + " | " + Core.formatSize(item.size) + " | " + Core.formatTime(item.edTime));
        if (canView) {
            builder.setPositiveButton("View", (dialog, which) -> doView(item)); // View
        }
        builder.setNeutralButton("Download", (dialog, which) -> doDownload(item)); // Download
        builder.setNegativeButton("Cancel", null); // Cancel
        builder.show();
    }

    // ===== view in-memory =====
    private void doView(Core.Scheduler.LsItem item) {
        Toast.makeText(this, "Loading...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                byte[] data = sched.CatAssist(item);
                if (data == null) {
                    runOnUiThread(() -> Toast.makeText(this, "Cannot view this file", Toast.LENGTH_SHORT).show());
                    return;
                }

                runOnUiThread(() -> {
                    Intent intent = new Intent(ListActivity.this, ViewActivity.class);
                    // store data in FCApp for transfer (avoid TransactionTooLargeException for large data)
                    ViewActivity.pendingData = data;
                    ViewActivity.pendingName = item.name;
                    startActivity(intent);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "View error: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    // ===== download via foreground service =====
    private void doDownload(Core.Scheduler.LsItem item) {
        if (item.isEmpty) {
            Toast.makeText(this, "Empty file", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent intent = new Intent(this, DownloadService.class);
        intent.putExtra("uid", item.uid);
        intent.putExtra("name", item.name);
        intent.putExtra("encSize", item.encSize);
        intent.putExtra("size", item.size);
        intent.putExtra("isCompress", item.isCompress);
        startForegroundService(intent);
        Toast.makeText(this, "Download started: " + item.name, Toast.LENGTH_SHORT).show();
    }

    // ===== helpers =====
    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private int resolveThemeColor(int attr) {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }
}
