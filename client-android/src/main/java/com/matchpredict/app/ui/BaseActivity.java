package com.matchpredict.app.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.matchpredict.app.MatchPredictApp;
import com.matchpredict.app.R;
import com.matchpredict.app.data.Repository;

abstract class BaseActivity extends AppCompatActivity {
    private static final int ANDROID_17 = 37;
    private static final int LOCAL_NETWORK_REQUEST = 1;

    protected Repository repository() {
        return ((MatchPredictApp) getApplication()).repository();
    }

    /** Sets the layout and keeps it clear of the system bars and the keyboard. */
    protected void setScreen(@LayoutRes int layout) {
        setContentView(layout);
        View root = ((ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        int left = root.getPaddingLeft();
        int top = root.getPaddingTop();
        int right = root.getPaddingRight();
        int bottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            view.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /** Android 17 blocks connections to servers on the local network until the user agrees. */
    protected void askForLocalNetwork() {
        if (Build.VERSION.SDK_INT >= ANDROID_17 && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.ACCESS_LOCAL_NETWORK}, LOCAL_NETWORK_REQUEST);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LOCAL_NETWORK_REQUEST && results.length > 0
                && results[0] != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, R.string.local_network_needed, Toast.LENGTH_LONG).show();
        }
    }

    /** Opens a screen and forgets everything behind it. */
    protected void restartAt(Class<?> activity) {
        startActivity(new Intent(this, activity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }
}
