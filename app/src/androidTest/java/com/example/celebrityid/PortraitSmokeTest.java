package com.example.celebrityid;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.Bundle;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseUser;
import java.io.File;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class PortraitSmokeTest extends Instrumentation {
    private boolean checkCloud;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        checkCloud = arguments != null && "true".equals(arguments.getString("cloud"));
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try (Recognition model = new Recognition(getTargetContext().getAssets())) {
            if (model.catalog.size() < 100) throw new AssertionError("Catalog is too small");
            model.exportIndex(new File(getTargetContext().getFilesDir(), "catalog.index"));
            Bitmap obama = Photos.asset(getTargetContext().getAssets(), "obama2.jpg");
            if (model.match(obama).index() != 0) throw new AssertionError("Independent Obama portrait did not match");
            for (String file : new String[]{"catalog/taylor_swift.jpg", "catalog/cristiano_ronaldo.jpg", "catalog/keanu_reeves.jpg"}) {
                int match = model.match(Photos.asset(getTargetContext().getAssets(), file)).index();
                if (match < 0 || !model.catalog.get(match).portrait().equals(file)) {
                    throw new AssertionError("Reference did not match " + file);
                }
            }
            Bitmap empty = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888);
            try {
                model.match(empty);
                throw new AssertionError("Empty photo produced a result");
            } catch (IllegalArgumentException expected) { }
            String thumbnail = Photos.inlineAvatar(Photos.avatar(obama));
            if (!thumbnail.startsWith(Photos.INLINE_AVATAR) || thumbnail.length() > 2048) {
                throw new AssertionError("Avatar exceeds cloud rules");
            }
            String cloud = checkCloud ? checkCloudAuth() : "";
            report.putString("stream", "PASS: " + model.catalog.size() + " portraits, independent Obama sample, "
                    + "Taylor Swift, Cristiano Ronaldo, Keanu Reeves, empty photo, cloud thumbnail." + cloud);
            finish(Activity.RESULT_OK, report);
        } catch (Throwable failure) {
            report.putString("stream", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private String checkCloudAuth() throws Exception {
        if (BuildConfig.LOCAL_FIREBASE) throw new AssertionError("Cloud test requires cloud build");
        Backend backend = Backend.get(getTargetContext());
        if (backend.auth.getCurrentUser() != null) {
            throw new IllegalStateException("Use an emulator with no signed-in cloud account");
        }
        String id = UUID.randomUUID().toString();
        String email = "android-smoke-" + id + "@example.com";
        String password = id + "-9fA";
        FirebaseUser temporary = Tasks.await(
                backend.auth.createUserWithEmailAndPassword(email, password), 25, TimeUnit.SECONDS).getUser();
        try {
            backend.auth.signOut();
            FirebaseUser signedIn = Tasks.await(
                    backend.auth.signInWithEmailAndPassword(email, password), 25, TimeUnit.SECONDS).getUser();
            if (!signedIn.getUid().equals(temporary.getUid())) throw new AssertionError("Account mismatch");
            Tasks.await(backend.profiles.child(signedIn.getUid()).get(), 25, TimeUnit.SECONDS);
            return " Android Firebase SDK: signup, login and authorized database read.";
        } finally {
            Tasks.await(temporary.delete(), 25, TimeUnit.SECONDS);
            backend.auth.signOut();
        }
    }
}
