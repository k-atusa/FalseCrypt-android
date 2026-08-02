package com.example.k7falsecrypt;

import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/**
 * In-memory file viewer.
 * Image extensions → ImageView, otherwise → TextView (as text).
 * Data is passed via static fields to avoid TransactionTooLargeException.
 */
public class ViewActivity extends AppCompatActivity {
    // static transfer (cleared after use)
    static byte[] pendingData;
    static String pendingName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.view_viewer);

        TextView titleText = findViewById(R.id.text_viewer_title);
        ImageView imageView = findViewById(R.id.image_viewer);
        ScrollView textScroll = findViewById(R.id.scroll_viewer_text);
        TextView textView = findViewById(R.id.text_viewer_content);

        byte[] data = pendingData;
        String name = pendingName;
        pendingData = null;
        pendingName = null;

        if (data == null || name == null) {
            titleText.setText("No data");
            return;
        }
        titleText.setText(name + " (" + Core.formatSize(data.length) + ")");

        if (Core.isImageExt(name)) {
            // image mode
            imageView.setVisibility(ImageView.VISIBLE);
            textScroll.setVisibility(ScrollView.GONE);

            android.graphics.Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bmp != null) {
                imageView.setImageBitmap(bmp);
            } else {
                // fallback to text if decode fails
                imageView.setVisibility(ImageView.GONE);
                textScroll.setVisibility(ScrollView.VISIBLE);
                textView.setText("(Failed to decode image)");
            }
        } else {
            // text mode
            imageView.setVisibility(ImageView.GONE);
            textScroll.setVisibility(ScrollView.VISIBLE);
            textView.setText(new String(data, java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
