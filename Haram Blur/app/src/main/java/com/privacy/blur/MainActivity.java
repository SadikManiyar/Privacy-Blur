package com.privacy.blur;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 100, REQ_CAPTURE = 101;
    private SharedPreferences sp;
    private LinearLayout box;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("p", MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handle(i);
    }

    private String pin() {
        return sp.getString("pin", "");
    }

    private void handle(Intent i) {
        final boolean pinOff = i != null && i.getBooleanExtra("pinoff", false);
        Runnable go = () -> {
            if (pinOff) {
                BlurService.setOn(false);
                finish();
            } else {
                build();
            }
        };
        if (!pin().isEmpty()) askPin(go);
        else go.run();
    }

    private void askPin(Runnable ok) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("पिन डालिए").setView(et).setCancelable(false)
                .setPositiveButton("ठीक है", (d, x) -> {
                    if (et.getText().toString().equals(pin())) {
                        ok.run();
                    } else {
                        toast("गलत पिन");
                        finish();
                    }
                })
                .setNegativeButton("रद्द", (d, x) -> finish())
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void build() {
        ScrollView sv = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 40, 40, 40);
        sv.addView(box);
        setContentView(sv);

        TextView t = new TextView(this);
        t.setText("Privacy Blur");
        t.setTextSize(24);
        box.addView(t);

        btn("चालू करें", v -> {
            if (BlurService.instance != null) toast("पहले से चालू है");
            else askOverlay();
        });
        btn("बंद करें", v -> stopService(new Intent(this, BlurService.class)));
        btn("10 मिनट के लिए रोकें", v -> {
            sp.edit().putLong("pauseUntil", System.currentTimeMillis() + 600000).apply();
            toast("10 मिनट के लिए रुका");
        });

        label("क्या ढकना है");
        sw("पुरुष का चेहरा", "man");
        sw("महिला की पूरी आकृति", "woman");
        sw("संवेदनशील अंग", "parts");

        label("ढकने का तरीका");
        RadioGroup rg = new RadioGroup(this);
        String[] names = {"धुंधले रंग", "ग्रे", "काला"};
        for (int i = 0; i < 3; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(names[i]);
            rb.setId(100 + i);
            rg.addView(rb);
        }
        rg.check(100 + sp.getInt("style", 0));
        rg.setOnCheckedChangeListener((g, id) -> sp.edit().putInt("style", id - 100).apply());
        box.addView(rg);

        bar("धुंधलेपन की ताकत", "blk", 4, 48, 16);
        bar("पहचान की सेंसिटिविटी (ज़्यादा = ज़्यादा पकड़ेगा)", "sens", 1, 100, 50);
        bar("जाँच का अंतर, मिलीसेकंड (ज़्यादा = बैटरी बचेगी)", "gap", 300, 3000, 700);
        bar("तैरते बटन का साइज़", "bsize", 24, 72, 36);
        bar("तैरते बटन की पारदर्शिता (कम = ज़्यादा पारदर्शी)", "balpha", 20, 100, 60);

        label("पिन लॉक (खाली छोड़कर सेव करेंगे तो हट जाएगा)");
        final EditText pe = new EditText(this);
        pe.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pe.setHint("नया पिन");
        box.addView(pe);
        btn("पिन सेव करें", v -> {
            sp.edit().putString("pin", pe.getText().toString()).apply();
            toast("सेव हो गया");
        });
    }

    private void label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setPadding(0, 32, 0, 8);
        box.addView(t);
    }

    private void btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(l);
        box.addView(b);
    }

    private void sw(String s, final String key) {
        Switch w = new Switch(this);
        w.setText(s);
        w.setTextSize(16);
        w.setPadding(0, 16, 0, 16);
        w.setChecked(sp.getBoolean(key, true));
        w.setOnCheckedChangeListener((v, c) -> sp.edit().putBoolean(key, c).apply());
        box.addView(w);
    }

    private void bar(String s, final String key, final int min, int max, int def) {
        label(s);
        SeekBar b = new SeekBar(this);
        b.setMax(max - min);
        b.setProgress(sp.getInt(key, def) - min);
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean u) {
                sp.edit().putInt(key, p + min).apply();
                BlurService.refresh();
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });
        box.addView(b);
    }

    private void askOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), REQ_OVERLAY);
        } else {
            askCapture();
        }
    }

    private void askCapture() {
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) askCapture();
        } else if (req == REQ_CAPTURE && res == RESULT_OK) {
            Intent svc = new Intent(this, BlurService.class);
            svc.putExtra("code", res);
            svc.putExtra("data", data);
            startForegroundService(svc);
            finish();
        }
    }
}
