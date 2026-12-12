package com.example.celebrityid;

import android.content.Context;

import com.google.android.gms.tasks.Task;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ServerValue;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageMetadata;
import com.google.firebase.storage.StorageReference;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class Backend {
    private static Backend instance;
    final FirebaseAuth auth;
    final DatabaseReference profiles;
    final DatabaseReference online;
    private final FirebaseDatabase database;
    private final DatabaseReference dialogs;
    private final FirebaseStorage storage;

    static synchronized Backend get(Context context) {
        if (instance == null) instance = new Backend(context.getApplicationContext());
        return instance;
    }

    private Backend(Context context) {
        FirebaseApp app;
        if (BuildConfig.LOCAL_FIREBASE) {
            app = FirebaseApp.initializeApp(context, new FirebaseOptions.Builder()
                    .setProjectId("demo-portraitid")
                    .setApplicationId("1:1234567890:android:1234567890abcdef")
                    .setApiKey("fake-api-key-for-emulator")
                    .setStorageBucket("demo-portraitid.appspot.com")
                    .build(), "portrait-emulator");
        } else {
            app = FirebaseApp.getInstance();
        }
        auth = FirebaseAuth.getInstance(app);
        database = FirebaseDatabase.getInstance(app, BuildConfig.DATABASE_URL);
        storage = BuildConfig.USE_FIREBASE_STORAGE ? FirebaseStorage.getInstance(app) : null;
        if (storage != null) storage.setMaxUploadRetryTimeMillis(20_000);
        if (BuildConfig.LOCAL_FIREBASE) {
            String host = "10.0.2.2";
            auth.useEmulator(host, 9099);
            database.useEmulator(host, 9000);
            storage.useEmulator(host, 9199);
        }
        profiles = database.getReference("Users_Profile_Info");
        dialogs = database.getReference("Dialogs");
        online = database.getReference(".info/connected");
    }

    void reconnect() {
        database.goOffline();
        database.goOnline();
    }

    Task<Void> saveProfile(String uid, String name, String bio, android.graphics.Bitmap avatar) {
        Map<String, Object> values = new HashMap<>();
        values.put("name", name);
        values.put("bio", bio);
        DatabaseReference profile = profiles.child(uid);
        if (avatar == null) return profile.updateChildren(values);
        if (storage == null) {
            values.put("avatarUrl", Photos.inlineAvatar(avatar));
            return profile.updateChildren(values);
        }

        StorageReference file = storage.getReference()
                .child("avatars").child(uid).child(UUID.randomUUID() + ".jpg");
        StorageMetadata metadata = new StorageMetadata.Builder()
                .setContentType("image/jpeg").setCacheControl("public,max-age=86400").build();
        return file.putBytes(Photos.jpeg(avatar), metadata)
                .onSuccessTask(upload -> file.getDownloadUrl())
                .onSuccessTask(url -> {
                    values.put("avatarUrl", url.toString());
                    return profile.updateChildren(values);
                }).addOnFailureListener(error -> file.delete());
    }

    DatabaseReference dialog(String me, String peer) {
        return me.compareTo(peer) < 0 ? dialogs.child(me).child(peer) : dialogs.child(peer).child(me);
    }

    Task<Void> send(String me, String peer, String body) {
        Map<String, Object> message = new HashMap<>();
        message.put("sender", me);
        message.put("body", body);
        message.put("sentAt", ServerValue.TIMESTAMP);
        return dialog(me, peer).push().setValue(message);
    }
}
