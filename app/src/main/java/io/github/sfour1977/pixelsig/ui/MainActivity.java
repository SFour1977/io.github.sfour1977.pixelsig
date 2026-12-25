package io.github.sfour1977.pixelsig.ui;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import io.github.sfour1977.pixelsig.BuildInfo;
import io.github.sfour1977.pixelsig.LogProvider;
import io.github.sfour1977.pixelsig.core.Config;
import io.github.sfour1977.pixelsig.core.IconState;
import io.github.sfour1977.pixelsig.core.Rat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** 设置页 + 预览。改动即时通过广播推给 SystemUI，状态栏会立刻重画。 */
public final class MainActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private IconState demo = new IconState(true, 4, 3, Rat.G5, false, true, false);

    private Config config;
    private PreviewView preview;
    private View scaleRow;
    private Switch autoSwitch;
    private Switch carvedSwitch;
    private Switch wideSwitch;
    private boolean logExported;
    private LinearLayout root;

    private final Runnable push = new Runnable() {
        @Override
        public void run() {
            ConfigClient.send(MainActivity.this, config);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF0E0F12);
        getWindow().setNavigationBarColor(0xFF0E0F12);
        config = Config.load(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.postDelayed(push, 250);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(push);
    }

    private void changed() {
        config.clamp();
        config.save(this);
        preview.setData(demo, config);
        handler.removeCallbacks(push);
        handler.postDelayed(push, 150);
    }

    /** 预览状态统一走这里，保留 dataEnabled 和漫游位，避免每次改滑块被重置。 */
    private void setDemo(boolean dual, int primary, int secondary, Rat rat,
                         boolean wifi, boolean tx, boolean rx, boolean roam) {
        demo = new IconState(dual, primary, secondary, rat, wifi, tx, rx,
                demo.dataEnabled, roam, roam);
        preview.setData(demo, config);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF0E0F12);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(32));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getInsets(WindowInsets.Type.statusBars()).top;
            v.setPadding(dp(16), dp(16) + top, dp(16), dp(32));
            return insets;
        });

        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("PixelSig");
        title.setTextColor(0xFFE8EAED);
        title.setTextSize(26);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("堆叠上层大信号始终代表所选数据流上网卡，切换上网卡后顺序会自动调换，无需担心无法分辨主次卡");
        sub.setTextColor(0xFF9AA0A6);
        sub.setTextSize(13);
        sub.setPadding(0, dp(4), 0, dp(14));
        root.addView(sub);

        preview = new PreviewView(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        plp.bottomMargin = dp(14);
        root.addView(preview, plp);
        preview.setData(demo, config);

        section("预览");

        LinearLayout previewCard = card();
        addSwitch(previewCard, "预览用双卡", "关掉看单卡满高效果", true, v -> {
            setDemo(v, demo.primaryLevel, demo.secondaryLevel,
                    demo.rat, demo.wifi, demo.tx, demo.rx, demo.primaryRoaming);
        });
        addSlider(previewCard, "主卡格数", 0, 4, demo.primaryLevel, "", v -> {
            setDemo(demo.dual, v, demo.secondaryLevel, demo.rat,
                    demo.wifi, demo.tx, demo.rx, demo.primaryRoaming);
        });
        addSlider(previewCard, "副卡格数", 0, 4, demo.secondaryLevel, "", v -> {
            setDemo(demo.dual, demo.primaryLevel, v, demo.rat,
                    demo.wifi, demo.tx, demo.rx, demo.primaryRoaming);
        });
        RadioGroup rats = new RadioGroup(this);
        rats.setOrientation(RadioGroup.HORIZONTAL);
        String[] ratNames = {"2G", "3G", "4G", "5G", "5A"};
        Rat[] ratValues = {Rat.G2, Rat.G3, Rat.G4, Rat.G5, Rat.G5A};
        for (int i = 0; i < ratNames.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(ratNames[i]);
            rb.setTextColor(0xFFE8EAED);
            rb.setTextSize(13);
            rb.setId(1000 + i);
            rb.setTag(ratValues[i]);
            rats.addView(rb);
        }
        rats.check(1003);
        rats.setOnCheckedChangeListener((group, checkedId) -> {
            Rat r = (Rat) findViewById(checkedId).getTag();
            setDemo(demo.dual, demo.primaryLevel, demo.secondaryLevel,
                    r, demo.wifi, demo.tx, demo.rx, demo.primaryRoaming);
        });
        previewCard.addView(rats);
        addSwitch(previewCard, "预览 WiFi 已连接", "看制式标与箭头是否按当前开关隐藏", demo.wifi, v -> {
            setDemo(demo.dual, demo.primaryLevel, demo.secondaryLevel,
                    demo.rat, v, demo.tx, demo.rx, demo.primaryRoaming);
        });
        addSwitch(previewCard, "预览漫游", "看柱上雕 R 与副卡最后一点镂空", false, v -> {
            setDemo(demo.dual, demo.primaryLevel, demo.secondaryLevel,
                    demo.rat, demo.wifi, demo.tx, demo.rx, v);
        });
        root.addView(previewCard);

        section("堆叠整体大小");
        LinearLayout sizeCard = card();
        autoSwitch = addSwitch(sizeCard, "跟随系统图标大小",
                "打开：按 ROM 给的图标槽自适应；关掉后用滑块手动定大小", config.autoScale, v -> {
                    config.autoScale = v;
                    updateScaleHint();
                    changed();
                });
        scaleRow = sliderRow("整体大小", 50, 140, config.scalePercent, "%", v -> {
            config.scalePercent = v;
            if (config.autoScale) {
                // 直接拖滑块就切到手动，不用先去找开关
                config.autoScale = false;
                if (autoSwitch != null) {
                    autoSwitch.setChecked(false);
                }
            }
            changed();
        });
        sizeCard.addView(scaleRow);
        TextView scaleTip = new TextView(this);
        scaleTip.setText("柱、副卡点、制式标、箭头一起缩放；超过 100% 可能被系统图标槽裁切。");
        scaleTip.setTextColor(0xFF8A9099);
        scaleTip.setTextSize(11);
        scaleTip.setPadding(dp(16), 0, dp(16), dp(10));
        sizeCard.addView(scaleTip);
        updateScaleHint();
        addSwitch(sizeCard, "每 10 分钟微移（防烧屏）",
                "垂直方向 0 / +0.8 / 0 / −0.8dp 循环，约 1–2px，不改变大小", config.burnInShift, v -> {
                    config.burnInShift = v;
                    changed();
                });
        addSwitch(sizeCard, "自定义信号区宽度",
                "改 ImageView 宽度，让父容器重新排版，其它图标会跟着重新定位", config.customSlotWidth, v -> {
                    config.customSlotWidth = v;
                    changed();
                });
        addSlider(sizeCard, "信号区宽度", 12, 30, config.slotWidthDp, "dp", v -> {
            config.slotWidthDp = v;
            changed();
        });
        addSlider(sizeCard, "水平偏移", -6, 6, config.offsetXdp, "dp", v -> {
            config.offsetXdp = v;
            changed();
        });
        addSlider(sizeCard, "垂直偏移", -6, 6, config.offsetYdp, "dp", v -> {
            config.offsetYdp = v;
            changed();
        });
        root.addView(sizeCard);

        section("绘制");
        LinearLayout drawCard = card();
        addSwitch(drawCard, "显示制式标", "2G / 3G / 4G / 5G / 5A，等高绘制", config.showRat, v -> {
            config.showRat = v;
            changed();
        });

        addSlider(drawCard, "制式标大小", 80, 140, config.ratScalePercent, "%", v -> {
            config.ratScalePercent = v;
            changed();
        });
        addSlider(drawCard, "制式标上下", -4, 4, config.ratOffsetYdp, "dp", v -> {
            config.ratOffsetYdp = v;
            changed();
        });
        addSwitch(drawCard, "显示上下行箭头", "顶边对齐第一根柱，底边压到格子底", config.showArrows, v -> {
            config.showArrows = v;
            changed();
        });
        addSwitch(drawCard, "显示漫游标识", "数据卡漫游时柱上雕 R，副卡最后一点中间镂空",
                config.showRoaming, v -> {
                    config.showRoaming = v;
                    changed();
                });
        carvedSwitch = addSwitch(drawCard, "漫游 R 雕刻在柱内",
                "样式 A：整根保留，R 从柱体下 1/3 挖出", config.roamCarved, v -> {
                    config.roamCarved = v;
                    if (v) {
                        config.roamWide = false;
                        if (wideSwitch != null) {
                            wideSwitch.setChecked(false);
                        }
                    }
                    changed();
                });
        wideSwitch = addSwitch(drawCard, "漫游 R 独立加宽",
                "样式 B：柱体下 1/3 断开，R 单独显示并拉满柱宽", config.roamWide, v -> {
                    config.roamWide = v;
                    if (v) {
                        config.roamCarved = false;
                        if (carvedSwitch != null) {
                            carvedSwitch.setChecked(false);
                        }
                    }
                    changed();
                });
        addSwitch(drawCard, "仅显示数据卡漫游", "副卡漫游时不镂空最后一点，只保留数据卡 R",
                config.roamOnlyPrimary, v -> {
                    config.roamOnlyPrimary = v;
                    changed();
                });
        addSwitch(drawCard, "WiFi 时隐藏制式标", "WiFi 连接时只隐藏 2G/3G/4G/5G/5A；有真实移动流量时临时显示",
                config.hideRatOnWifi, v -> {
                    config.hideRatOnWifi = v;
                    changed();
                });
        addSwitch(drawCard, "WiFi 时隐藏上下行箭头", "WiFi 连接时只隐藏箭头；有真实移动流量时临时显示",
                config.hideArrowsOnWifi, v -> {
                    config.hideArrowsOnWifi = v;
                    changed();
                });
        addSwitch(drawCard, "WiFi 有流量时重现制式标", "默认关：WiFi 下即使有移动流量也不显示制式标",
                config.showRatOnWifiTraffic, v -> {
                    config.showRatOnWifiTraffic = v;
                    changed();
                });
        addSwitch(drawCard, "WiFi 有流量时重现箭头", "默认关：WiFi 下即使有移动流量也不显示箭头",
                config.showArrowsOnWifiTraffic, v -> {
                    config.showArrowsOnWifiTraffic = v;
                    changed();
                });
        root.addView(drawCard);

        section("外观");
        LinearLayout lookCard = card();
        TextView colorLabel = label("图标颜色");
        lookCard.addView(colorLabel);
        RadioGroup colors = new RadioGroup(this);
        colors.setOrientation(RadioGroup.HORIZONTAL);
        String[] colorNames = {"跟随系统", "白色", "黑色"};
        for (int i = 0; i < colorNames.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(colorNames[i]);
            rb.setTextColor(0xFFE8EAED);
            rb.setTextSize(13);
            rb.setId(2000 + i);
            colors.addView(rb);
        }
        colors.check(2000 + Math.max(0, Math.min(2, config.colorMode)));
        colors.setOnCheckedChangeListener((group, checkedId) -> {
            config.colorMode = checkedId - 2000;
            changed();
        });
        lookCard.addView(colors);
        root.addView(lookCard);

        Button reset = new Button(this);
        reset.setText("恢复默认设置（长按 10 秒导出日志）");
        reset.setAllCaps(false);
        Runnable exportOnHold = () -> {
            logExported = true;
            exportLog();
        };
        reset.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    logExported = false;
                    handler.postDelayed(exportOnHold, 10000L);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(exportOnHold);
                    break;
                default:
                    break;
            }
            return false;
        });
        reset.setOnClickListener(v -> {
            if (logExported) {
                logExported = false;
                return;
            }
            handler.removeCallbacks(exportOnHold);
            config = new Config();
            config.save(this);
            ConfigClient.send(this, config);
            recreate();
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(8);
        root.addView(reset, blp);

        TextView footer = new TextView(this);
        footer.setText("使用：LSPosed 启用模块 → 作用域勾选「系统界面」→ 重启手机。\n"
                + "作者：酷安 白水加糖注汽\n"
                + "v" + BuildInfo.VERSION_NAME);
        footer.setTextColor(0xFF7F858D);
        footer.setTextSize(11);
        footer.setPadding(0, dp(16), 0, 0);
        root.addView(footer);
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        card.setBackground(round(0xFF171A20, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private Switch addSwitch(LinearLayout parent, String title, String desc,
                             boolean value, BoolSetter setter) {
        Switch sw = new Switch(this);
        sw.setText(title);
        sw.setTextColor(0xFFE8EAED);
        sw.setTextSize(15);
        sw.setChecked(value);
        sw.setPadding(dp(12), dp(8), dp(12), dp(8));
        sw.setOnCheckedChangeListener((button, checked) -> {
            setter.set(checked);
        });
        parent.addView(sw);
        if (desc != null && !desc.isEmpty()) {
            TextView d = new TextView(this);
            d.setText(desc);
            d.setTextColor(0xFF8A9099);
            d.setTextSize(11);
            d.setPadding(dp(16), 0, dp(16), dp(8));
            parent.addView(d);
        }
        return sw;
    }

    private void exportLog() {
        new Thread(() -> {
            String text = readMirror();
            if (text.isEmpty()) {
                text = readViaSu();
            }
            if (text.isEmpty()) {
                toast("还没有日志：先在 LSPosed 启用模块、重启一次系统界面，再点导出。");
                return;
            }
            String header = "--- PixelSig " + BuildInfo.VERSION_NAME + "  "
                    + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date())
                    + " ---\n";
            toast(writeToDownloads(header + text));
        }).start();
    }

    /** 模块 App 自己保存的镜像日志（SystemUI 通过 ContentProvider 推过来，不需要 root）。 */
    private String readMirror() {
        File file = new File(getFilesDir(), LogProvider.FILE_NAME);
        if (!file.exists() || file.length() == 0) {
            return "";
        }
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return "";
        }
    }

    /** 兜底：root 下把 SystemUI 可能落盘的几个位置都拼起来。 */
    private String readViaSu() {
        String cmd = "cat /data/system/pixelsig.log /data/local/tmp/pixelsig.log "
                + "/data/user_de/0/com.android.systemui/files/pixelsig.log "
                + "/data/data/com.android.systemui/files/pixelsig.log 2>/dev/null";
        String su = new File("/system/bin/su").exists() ? "/system/bin/su" : "su";
        try {
            Process process = new ProcessBuilder(su, "-c", cmd)
                    .redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 2 * 1024 * 1024) {
                    out.write(buf, 0, n);
                }
            }
            process.waitFor(8, TimeUnit.SECONDS);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return "";
        }
    }

    private String writeToDownloads(String text) {
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, "pixelsig.log");
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                return "写入 Download 失败";
            }
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) {
                    return "写入 Download 失败";
                }
                os.write(text.getBytes(StandardCharsets.UTF_8));
            }
            shareLog(uri);
            return "已导出到 Download/pixelsig.log（" + text.length() + " 字符）";
        } catch (Throwable t) {
            return "写入 Download 失败：" + t;
        }
    }

    private void shareLog(Uri uri) {
        runOnUiThread(() -> {
            try {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(send, "分享诊断日志"));
            } catch (Throwable t) {
                toast("分享失败：" + t);
            }
        });
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    private void updateScaleHint() {
        if (scaleRow != null) {
            scaleRow.setAlpha(config.autoScale ? 0.55f : 1f);
        }
    }

    private void addSlider(LinearLayout parent, String title, int min, int max, int value,
                           String suffix, IntSetter setter) {
        parent.addView(sliderRow(title, min, max, value, suffix, setter));
    }

    private View sliderRow(String title, int min, int max, int value, String suffix,
                           IntSetter setter) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(0xFFE8EAED);
        name.setTextSize(13);
        TextView val = new TextView(this);
        val.setText(value + suffix);
        val.setTextColor(0xFF8AB4F8);
        val.setTextSize(13);
        val.setGravity(Gravity.END);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(val);
        box.addView(head);

        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                val.setText(v + suffix);
                if (fromUser) {
                    setter.set(v);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        return box;
    }

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFE8EAED);
        tv.setTextSize(13);
        tv.setPadding(dp(16), dp(8), dp(16), dp(2));
        return tv;
    }

    private void section(String title) {
        TextView tv = new TextView(this);
        tv.setText(title.toUpperCase());
        tv.setTextColor(0xFF8A9099);
        tv.setTextSize(11);
        tv.setLetterSpacing(0.08f);
        tv.setPadding(dp(6), dp(6), dp(6), dp(6));
        root.addView(tv);
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radiusDp));
        return bg;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    private interface IntSetter {
        void set(int value);
    }
}
