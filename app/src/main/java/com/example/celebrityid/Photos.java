package com.example.celebrityid;

import android.content.ContentResolver;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Rect;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class Photos {
    static Bitmap read(ContentResolver resolver, Uri uri) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri),
                (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int longest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    int sample = Math.max(1, (longest + 1399) / 1400);
                    decoder.setTargetSampleSize(sample);
                });
    }

    static Bitmap asset(AssetManager assets, String path) throws IOException {
        try (InputStream input = assets.open(path)) {
            Bitmap bitmap = BitmapFactory.decodeStream(input);
            if (bitmap == null) throw new IOException("Image decode failed: " + path);
            return bitmap;
        }
    }

    static Bitmap square(Bitmap source, Rect region, int size) {
        Bitmap crop = Bitmap.createBitmap(source, region.left, region.top, region.width(), region.height());
        return Bitmap.createScaledBitmap(crop, size, size, true);
    }

    static Bitmap avatar(Bitmap source) {
        int side = Math.min(source.getWidth(), source.getHeight());
        int left = (source.getWidth() - side) / 2;
        int top = (source.getHeight() - side) / 2;
        return square(source, new Rect(left, top, left + side, top + side), 512);
    }

    static byte[] jpeg(Bitmap bitmap) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
            throw new IllegalStateException("JPEG encoding failed");
        }
        return output.toByteArray();
    }
}
