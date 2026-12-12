package com.example.celebrityid;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;
import com.google.mlkit.vision.face.FaceLandmark;

import org.tensorflow.lite.Interpreter;
import org.json.JSONArray;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.ArrayList;

final class Recognition implements AutoCloseable {
    private static final int SIZE = 112;
    private static final double THRESHOLD = 0.60;
    private static final double MARGIN = 0.08;
    record Celebrity(String name, String description, String portrait) {}

    record Result(int index, double similarity) {}

    private final AssetManager assets;
    final List<Celebrity> catalog;
    private final FaceDetector detector = FaceDetection.getClient(new FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).build());
    private Interpreter model;
    private float[][] references;

    Recognition(AssetManager assets) {
        this.assets = assets;
        List<Celebrity> entries = new ArrayList<>();
        entries.add(new Celebrity("Барак Обама", "44-й президент США · 2009–2017", "obama.jpg"));
        entries.add(new Celebrity("Джо Байден", "46-й президент США · 2021–2025", "biden.jpg"));
        try (InputStream json = assets.open("catalog.json")) {
            JSONArray list = new JSONArray(new String(readBytes(json), java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < list.length(); i++) {
                var item = list.getJSONObject(i);
                entries.add(new Celebrity(item.getString("name"), item.getString("description"), item.getString("portrait")));
            }
        } catch (Exception error) {
            android.util.Log.e("PortraitID", "Catalog could not be loaded", error);
        }
        catalog = java.util.Collections.unmodifiableList(entries);
    }

    Result match(Bitmap photo) throws Exception {
        float[] input = describe(faceCrop(photo, false));
        if (references == null) references = loadIndex();
        int best = -1;
        double top = -1;
        double second = -1;
        for (int i = 0; i < references.length; i++) {
            if (references[i] == null) continue;
            double score = cosine(input, references[i]);
            if (score > top) {
                second = top;
                top = score;
                best = i;
            } else {
                second = Math.max(second, score);
            }
        }
        return new Result(top >= THRESHOLD && top - second >= MARGIN ? best : -1, top);
    }

    private float[][] loadIndex() throws Exception {
        try (DataInputStream input = new DataInputStream(assets.open("catalog.index"))) {
            if (input.readInt() != catalog.size()) throw new IOException("Catalog size mismatch");
            float[][] index = new float[catalog.size()][192];
            for (int i = 0; i < catalog.size(); i++) {
                if (!catalog.get(i).portrait().equals(input.readUTF())) throw new IOException("Catalog entry mismatch");
                for (int j = 0; j < index[i].length; j++) index[i][j] = input.readFloat();
            }
            return index;
        } catch (IOException missingOrInvalidIndex) {
            return generateIndex();
        }
    }

    private float[][] generateIndex() throws Exception {
        float[][] index = new float[catalog.size()][];
        List<String> invalid = new ArrayList<>();
        for (int i = 0; i < catalog.size(); i++) {
            Celebrity person = catalog.get(i);
            try {
                Bitmap photo = Photos.asset(assets, person.portrait());
                Bitmap face = faceCrop(photo, true);
                index[i] = describe(face);
            } catch (IllegalArgumentException error) {
                invalid.add(person.portrait() + " (" + error.getMessage() + ")");
            }
        }
        if (!invalid.isEmpty()) throw new IOException("Invalid catalog portraits: " + String.join(", ", invalid));
        return index;
    }

    void exportIndex(File destination) throws Exception {
        references = generateIndex();
        try (DataOutputStream output = new DataOutputStream(new FileOutputStream(destination))) {
            output.writeInt(catalog.size());
            for (int i = 0; i < catalog.size(); i++) {
                output.writeUTF(catalog.get(i).portrait());
                for (float value : references[i]) output.writeFloat(value);
            }
        }
    }

    private Bitmap faceCrop(Bitmap source, boolean reference) throws Exception {
        List<Face> faces = Tasks.await(detector.process(InputImage.fromBitmap(source, 0)));
        if (faces.isEmpty()) throw new IllegalArgumentException("Лицо не найдено. Выберите более чёткий портрет.");
        if (faces.size() != 1 && !reference) throw new IllegalArgumentException("Выберите снимок, на котором ровно одно лицо.");
        Face face = faces.get(0);
        for (Face candidate : faces) {
            if (area(candidate.getBoundingBox()) > area(face.getBoundingBox())) face = candidate;
        }
        Rect box = face.getBoundingBox();
        if (box.width() < 45 || box.height() < 45) {
            throw new IllegalArgumentException("Лицо слишком маленькое. Выберите портрет крупным планом.");
        }
        FaceLandmark leftEye = face.getLandmark(FaceLandmark.LEFT_EYE);
        FaceLandmark rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE);
        if (leftEye != null && rightEye != null) {
            PointF a = leftEye.getPosition();
            PointF b = rightEye.getPosition();
            PointF left = a.x < b.x ? a : b;
            PointF right = a.x < b.x ? b : a;
            Matrix alignment = new Matrix();
            if (right.x - left.x > 10 && alignment.setPolyToPoly(
                    new float[] {left.x, left.y, right.x, right.y}, 0,
                    new float[] {38, 51, 74, 51}, 0, 2)) {
                Bitmap aligned = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(aligned);
                canvas.drawColor(0xff808080);
                canvas.drawBitmap(source, alignment, new Paint(Paint.FILTER_BITMAP_FLAG));
                return aligned;
            }
        }
        int side = Math.min(Math.round(Math.max(box.width(), box.height()) * 1.12f),
                Math.min(source.getWidth(), source.getHeight()));
        int left = Math.max(0, Math.min(box.centerX() - side / 2, source.getWidth() - side));
        int top = Math.max(0, Math.min(box.centerY() - side / 2, source.getHeight() - side));
        return Photos.square(source, new Rect(left, top, left + side, top + side), SIZE);
    }

    private static long area(Rect box) {
        return (long) box.width() * box.height();
    }

    private float[] describe(Bitmap face) throws Exception {
        if (model == null) {
            try (InputStream stream = assets.open("MobileFaceNet.tflite")) {
                byte[] weights = readBytes(stream);
                ByteBuffer buffer = ByteBuffer.allocateDirect(weights.length).order(ByteOrder.nativeOrder());
                buffer.put(weights).rewind();
                model = new Interpreter(buffer, new Interpreter.Options().setNumThreads(2));
            }
        }
        int[] pixels = new int[SIZE * SIZE];
        face.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        ByteBuffer input = ByteBuffer.allocateDirect(2 * SIZE * SIZE * 3 * Float.BYTES)
                .order(ByteOrder.nativeOrder());
        for (int batch = 0; batch < 2; batch++) {
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    int color = pixels[y * SIZE + (batch == 0 ? x : SIZE - x - 1)];
                    input.putFloat((((color >> 16) & 255) - 127.5f) / 128f);
                    input.putFloat((((color >> 8) & 255) - 127.5f) / 128f);
                    input.putFloat(((color & 255) - 127.5f) / 128f);
                }
            }
        }
        input.rewind();
        float[][] output = new float[2][192];
        model.run(input, output);
        float[] embedding = new float[192];
        for (int i = 0; i < embedding.length; i++) embedding[i] = (output[0][i] + output[1][i]) / 2;
        return embedding;
    }

    private static byte[] readBytes(InputStream stream) throws java.io.IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int count;
        while ((count = stream.read(chunk)) != -1) bytes.write(chunk, 0, count);
        return bytes.toByteArray();
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0;
        double powerA = 0;
        double powerB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            powerA += a[i] * a[i];
            powerB += b[i] * b[i];
        }
        return dot / Math.sqrt(powerA * powerB);
    }

    @Override public void close() {
        detector.close();
        if (model != null) model.close();
    }
}
