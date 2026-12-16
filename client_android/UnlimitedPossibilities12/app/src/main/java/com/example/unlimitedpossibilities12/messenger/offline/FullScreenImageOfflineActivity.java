package com.example.unlimitedpossibilities12.messenger.offline;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.example.unlimitedpossibilities12.R;

import java.io.InputStream;
import java.io.OutputStream;

public class FullScreenImageOfflineActivity extends AppCompatActivity {

    public static final String EXTRA_IMAGE_URI = "image_uri";

    public static void open(android.content.Context context, Uri imageUri) {
        Intent intent = new Intent(context, FullScreenImageOfflineActivity.class);
        intent.putExtra(EXTRA_IMAGE_URI, imageUri.toString());
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fullscreen_image_offline);

        com.github.chrisbanes.photoview.PhotoView imageView = findViewById(R.id.fullscreen_image);
        ImageView btnSave = findViewById(R.id.btn_save);
        ImageView btnShare = findViewById(R.id.share_image_button);
        ImageView btnClose = findViewById(R.id.close_image_button);

        String uriString = getIntent().getStringExtra(EXTRA_IMAGE_URI);
        if (uriString != null) {
            Uri uri = Uri.parse(uriString);
            Glide.with(this)
                    .load(uri)
                    .into(imageView);
        } else {
            Toast.makeText(this, "Image not found", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        /* Закрывается, как в обычной переписке: крестиком слева сверху и
           нажатием по самому снимку (щипок и двойное нажатие остаются за
           PhotoView). Под просмотром верхняя строка тоже чёрная. */
        btnClose.setOnClickListener(v -> finish());
        imageView.setOnPhotoTapListener((вид, x, y) -> finish());
        getWindow().setStatusBarColor(android.graphics.Color.BLACK);

        btnSave.setOnClickListener(v -> saveImageToGallery());
        btnShare.setOnClickListener(v -> поделиться(Uri.parse(uriString)));
    }

    /** Отдать снимок в другое приложение — как кнопка «поделиться» в обычной переписке. */
    private void поделиться(Uri снимок) {
        try {
            Uri наружу = снимок;
            if ("file".equals(снимок.getScheme()) && снимок.getPath() != null) {
                наружу = androidx.core.content.FileProvider.getUriForFile(
                        this, getPackageName() + ".fileprovider", new java.io.File(снимок.getPath()));
            }
            Intent куда = new Intent(Intent.ACTION_SEND);
            куда.setType("image/*");
            куда.putExtra(Intent.EXTRA_STREAM, наружу);
            куда.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(куда, getString(R.string.image_viewer_share)));
        } catch (Exception e) {
            Toast.makeText(this, "Could not share the photo", Toast.LENGTH_SHORT).show();
        }
    }

    private void saveImageToGallery() {
        String uriString = getIntent().getStringExtra(EXTRA_IMAGE_URI);
        if (uriString == null) return;

        Uri sourceUri = Uri.parse(uriString);
        String fileName = "UP12_Offline_" + System.currentTimeMillis() + ".jpg";

        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Messenger UP12");

            ContentResolver resolver = getContentResolver();
            Uri targetUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);

            if (targetUri != null) {
                try (InputStream in = resolver.openInputStream(sourceUri);
                     OutputStream out = resolver.openOutputStream(targetUri)) {

                    if (in != null && out != null) {
                        byte[] buffer = new byte[4096];
                        int bytesRead;
                        while ((bytesRead = in.read(buffer)) != -1) {
                            out.write(buffer, 0, bytesRead);
                        }
                    }
                }
                Toast.makeText(this, "Image saved to Gallery", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Failed to save image", Toast.LENGTH_SHORT).show();
            e.printStackTrace();
        }
    }
}
