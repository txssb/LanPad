package cn.lanpad.touch;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import java.net.*;

/** A foreground-only, Wi-Fi-only trackpad. No background service or accessibility access. */
public final class MainActivity extends Activity implements PadGestures.Sink, PadServer.Listener {
    static final int BG=0xff0d121a, SURFACE=0xff18212d, BORDER=0xff2a394a,
        FG=0xfff4f7fb, MUTED=0xffa5b4c7, ACCENT=0xff65e6c1, INK=0xff0c2823;
    private float scale;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private PadServer server;
    private PadGestures gestures;
    private LinearLayout page, header, top, line, body;
    private TextView status, action;
    private PadArea pad;
    private TextView left, right;
    private boolean active, paused, online, vibrate, wide, confirmed;
    private int held, tapped;
    private String address="", peer="", mode="", pairCode="";
    private AlertDialog settings, directions;
    private static final int[] ORIENTATIONS = {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
    };
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!active) return;
            refresh();
            main.postDelayed(this, 2000);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        paused = saved!=null && saved.getBoolean("paused",false);
        scale = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("lanpad", MODE_PRIVATE);
        setRequestedOrientation(ORIENTATIONS[screenChoice()]);
        gestures = new PadGestures(scale, this);
        preferences();
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        else w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        page = column();
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = insets.getSystemWindowInsetTop(), bottom = insets.getSystemWindowInsetBottom();
            int l=insets.getSystemWindowInsetLeft(), r=insets.getSystemWindowInsetRight();
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                top = safe.top; bottom = safe.bottom; l = safe.left; r = safe.right;
            } else if (insets.getDisplayCutout() != null) {
                DisplayCutout safe = insets.getDisplayCutout();
                l = Math.max(l, safe.getSafeInsetLeft());
                r = Math.max(r, safe.getSafeInsetRight());
                top = Math.max(top, safe.getSafeInsetTop());
                bottom = Math.max(bottom, safe.getSafeInsetBottom());
            }
            view.setPadding(l+dp(16),top+dp(wide?2:8),r+dp(16),bottom+dp(wide?6:13));
            return insets;
        });
        header = column();
        top = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.icon);
        logo.setBackground(shape(0xff111b26,11,0));
        logo.setClipToOutline(true);
        top.addView(logo, dp(39),dp(39));
        TextView brand = label("LanPad", 23, FG, true);
        brand.setPadding(dp(10),0,0,dp(2));
        brand.setSingleLine();
        brand.setAutoSizeTextTypeUniformWithConfiguration(12,23,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        top.addView(brand,new LinearLayout.LayoutParams(0,-1,1));
        TextView rotate = button("方向", SURFACE, ACCENT);
        rotate.setOnClickListener(v -> showDirections());
        top.addView(rotate,dp(64),dp(42));
        top.addView(new Space(this),dp(8),1);
        TextView config = button("设置", SURFACE, FG);
        config.setOnClickListener(v -> showSettings());
        top.addView(config, dp(64),dp(42));
        header.addView(top);

        line = row();
        status = label("",14, MUTED,false);
        status.setSingleLine();
        status.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        line.addView(status,new LinearLayout.LayoutParams(0,-1,1));
        action = label("",14, ACCENT,true);
        action.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        action.setOnClickListener(v -> {
            paused = !paused;
            stopServer();
            refresh();
        });
        line.addView(action, dp(68),-1);
        header.addView(line);
        page.addView(header,-1,-2);
        body = column();
        page.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        layoutFor(getResources().getConfiguration());
        setContentView(page);
    }

    private int screenChoice() {
        int value=prefs.getInt("screen",0);
        return value>=0 && value<ORIENTATIONS.length ? value : 0;
    }
    private void layoutFor(Configuration config) {
        wide = config.orientation==Configuration.ORIENTATION_LANDSCAPE;
        boolean compact = wide && config.screenWidthDp>=620;
        header.setOrientation(compact ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        top.setLayoutParams(new LinearLayout.LayoutParams(compact?dp(306):-1,dp(wide?50:56)));
        line.setLayoutParams(new LinearLayout.LayoutParams(compact?0:-1,dp(compact?50:wide?35:49),compact?1:0));
        line.setPadding(compact?dp(18):0,0,0,0);
        page.requestApplyInsets();
    }
    @Override public void onConfigurationChanged(Configuration next) {
        super.onConfigurationChanged(next);
        if (page==null || body==null) return;
        // Android supplies touch coordinates in the new screen axes. Rebuild the
        // layout only, keeping the active session and the user's extra rotation.
        release();
        layoutFor(next);
        if (!mode.isEmpty()) {
            String saved=mode;
            mode="";
            render(saved);
        }
    }

    private int dp(float v) { return Math.round(v*scale); }
    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setMotionEventSplittingEnabled(true);
        return v;
    }
    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMotionEventSplittingEnabled(true);
        return v;
    }
    private GradientDrawable shape(int color, int radius, int edge) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (edge != 0) d.setStroke(dp(1),edge);
        return d;
    }
    private TextView label(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTypeface(Typeface.create("sans-serif",bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }
    private TextView button(String value, int color, int fg) {
        TextView t=label(value,15,fg,true);
        t.setGravity(Gravity.CENTER);
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed}, shape(color==ACCENT?0xff40bea0:0xff31574f,16,0));
        d.addState(new int[]{},shape(color,16,color==ACCENT?0:BORDER));
        t.setBackground(d);
        t.setClickable(true); t.setFocusable(true);
        return t;
    }
    private void space(LinearLayout v, int height) { v.addView(new Space(this),1,dp(height)); }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        main.removeCallbacks(watch);
        watch.run();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("paused",paused);
        super.onSaveInstanceState(state);
    }
    @Override protected void onPause() {
        active = false;
        main.removeCallbacks(watch);
        stopServer();
        super.onPause();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus && gestures != null) release();
    }

    private InetAddress wifi() {
        ConnectivityManager cm = (ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities cap = cm.getNetworkCapabilities(n);
            if (cap == null || !cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            LinkProperties props = cm.getLinkProperties(n);
            if (props == null) continue;
            for (LinkAddress la : props.getLinkAddresses()) {
                InetAddress ip = la.getAddress();
                if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) return ip;
            }
        }
        return null;
    }
    private boolean paired() { return prefs.contains(PadServer.SAVED); }

    private void refresh() {
        if (!active) return;
        InetAddress ip = wifi();
        String next = ip==null ? "" : ip.getHostAddress();
        if (!next.equals(address)) {
            stopServer();
            address=next;
        }
        if (paused) render("paused");
        else if (ip == null) render("wifi");
        else if (server==null) {
            server = new PadServer(ip,prefs,this);
            render("starting");
            server.start();
        }
    }
    private void stopServer() {
        UsbEnrollment.available = null;
        release();
        online=false;
        confirmed=false;
        PadServer old=server;
        server=null;
        if (old!=null) old.shutdown();
        mode="";
        body.setKeepScreenOn(false);
    }
    @Override public void state(PadServer source, String state, String host, String code) {
        main.post(() -> {
            if (server!=source || !active) return;
            if (!state.equals("pairing") || !pairCode.equals(code)) confirmed=false;
            peer=host;
            pairCode=code;
            if (state.equals("failed")) { server=null; }
            render(state);
        });
    }
    private void render(String next) {
        if (next.equals(mode)) return;
        mode=next;
        release();
        online=mode.equals("online");
        UsbEnrollment.available = mode.equals("waiting") && !paired() ? server : null;
        body.setKeepScreenOn(online || mode.equals("pairing"));
        body.removeAllViews();
        pad=null; left=null; right=null;
        status.setTextColor(online?ACCENT:MUTED);
        action.setText(paused?"恢复":"暂停");
        action.setVisibility(mode.equals("wifi") || mode.equals("pairing") ? View.GONE : View.VISIBLE);
        if (online) {
            status.setText("●  已连接   ·   " + peer);
            showPad();
            return;
        }
        boolean match = mode.equals("pairing");
        String title, value, hint;
        status.setText("●  "+(paused?"已暂停":match?"配对请求来自 "+peer:
                mode.equals("waiting")?"等待电脑连接":mode.equals("wifi")?"未连接 Wi-Fi":
                mode.equals("failed")?"连接异常":"正在准备"));
        if (match) {
            title="核对配对码";
            value=pairCode.substring(0,4)+" "+pairCode.substring(4);
            hint="请确认电脑显示相同的数字，\n然后在两台设备上确认配对。";
            if (settings!=null) settings.dismiss();
            if (directions!=null) directions.dismiss();
        } else if (paused) {
            title="触控板已暂停"; value=""; hint="轻点右上方的「恢复」即可重新连接。";
        } else if (address.isEmpty()) {
            title="请先连接 Wi-Fi"; value=""; hint="手机和电脑需要在同一局域网内，\n请使用带有内网 IPv4 地址的 Wi-Fi。";
        } else if (mode.equals("failed")) {
            title="暂时无法连接"; value=""; hint="请检查 Wi-Fi 连接，正在自动重试。";
        } else {
            title="手机 Wi-Fi 地址";
            value=address;
            hint=paired()?"打开电脑上的 LanPad 即可自动连接。\n如果地址有变化，请在电脑端更新。":
                    "在电脑上打开 LanPad.exe，\n输入上方地址，再点击「配对连接」。";
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(12),dp(wide?10:26),dp(12),dp(wide?10:26));
        card.setBackground(shape(SURFACE,28,BORDER));
        TextView tag=label(title,16,MUTED,false);
        tag.setGravity(Gravity.CENTER);
        card.addView(tag,-1,-2);
        space(card,wide?3:13);
        if (!value.isEmpty()) {
            TextView number=label(value,36,ACCENT,true);
            number.setSingleLine();
            number.setAutoSizeTextTypeUniformWithConfiguration(18,36,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            number.setGravity(Gravity.CENTER);
            card.addView(number,-1,dp(wide?44:56));
            space(card,wide?6:22);
        }
        TextView details=label(hint,15,FG,false);
        details.setGravity(Gravity.CENTER);
        details.setLineSpacing(dp(5),1);
        card.addView(details,-1,-2);
        if (match) {
            space(card,wide?10:28);
            TextView yes=button("确认配对", ACCENT,INK);
            if (confirmed) {
                yes.setEnabled(false);
                yes.setText("等待电脑确认…");
            }
            yes.setOnClickListener(v -> {
                confirmed=true;
                if (server!=null) server.decide(true);
                yes.setEnabled(false); yes.setText("等待电脑确认…");
            });
            TextView no=button("拒绝", SURFACE,FG);
            no.setOnClickListener(v -> { if (server!=null) server.decide(false); });
            if (wide) {
                LinearLayout choices=row();
                choices.addView(no,dp(120),dp(46));
                choices.addView(new Space(this),dp(12),1);
                choices.addView(yes,dp(190),dp(46));
                card.addView(choices,-2,-2);
            } else {
                card.addView(yes,dp(225),dp(54));
                space(card,12);
                card.addView(no,dp(225),dp(50));
            }
        }
        scroll.addView(card,-1,-2);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        TextView note=label(match?"仅确认你本人发起的请求":"切换到其他应用或锁屏会断开连接",13,MUTED,false);
        note.setGravity(Gravity.CENTER);
        body.addView(note,-1,dp(wide?31:49));
    }

    private void showPad() {
        pad = new PadArea();
        body.addView(pad, new LinearLayout.LayoutParams(-1,0,1));
        space(body,wide?7:12);
        LinearLayout keys = row();
        left=key("左键",1); right=key("右键",2);
        keys.addView(left, new LinearLayout.LayoutParams(0,-1,1));
        keys.addView(new Space(this),dp(12),1);
        keys.addView(right, new LinearLayout.LayoutParams(0,-1,1));
        body.addView(keys,-1,dp(wide?52:76));
    }
    private TextView key(String label,int bit) {
        TextView button=button(label,SURFACE,FG);
        button.setOnTouchListener((v,e) -> {
            switch(e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!online) return false;
                    v.setPressed(true); held|=bit; feedback(); transmit(); break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false); held&=~bit; transmit(); break;
            }
            return true;
        });
        return button;
    }
    private void release() {
        gestures.cancel();
        if (pad!=null) { pad.count=0; pad.invalidate(); }
        if (left!=null) { left.setPressed(false); right.setPressed(false); }
        if (held!=0 || tapped!=0) { held=tapped=0; transmit(); }
    }
    private void transmit() {
        if (online && server!=null) server.send("B "+(held|tapped));
    }
    @Override public void move(int dx,int dy) {
        if (online && server!=null) server.send("M "+dx+" "+dy);
    }
    @Override public void scroll(int v,int h) {
        if (online && server!=null) server.send("S "+v+" "+h);
    }
    @Override public void buttons(int mask) { tapped=mask; transmit(); }
    @Override public void feedback() {
        if (vibrate) body.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    private class PadArea extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] x=new float[4], y=new float[4];
        int count;
        PadArea() {
            super(MainActivity.this);
            setBackground(shape(0xff141d29,28,BORDER));
            setClipToOutline(true);
            setContentDescription("触控区域");
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!online) return false;
            int a=e.getActionMasked();
            count=0;
            if (a!=MotionEvent.ACTION_CANCEL && a!=MotionEvent.ACTION_UP)
                for (int i=0;i<e.getPointerCount() && count<4;i++) {
                    if (a==MotionEvent.ACTION_POINTER_UP && i==e.getActionIndex()) continue;
                    x[count]=e.getX(i); y[count++]=e.getY(i);
                }
            postInvalidateOnAnimation();
            return gestures.onTouch(this,e);
        }
        @Override protected void onDraw(Canvas c) {
            float cx=getWidth()/2f, cy=getHeight()/2f;
            p.setColor(0xff2b3849);
            int step=dp(23);
            for (float i=cx%step;i<getWidth();i+=step)
                for (float j=cy%step;j<getHeight();j+=step)
                    c.drawCircle(i,j,.82f*scale,p);
            if (count==0 && getHeight()>=dp(140)) {
                p.setTextAlign(Paint.Align.CENTER);
                p.setColor(0xff647f89);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2));
                c.drawCircle(cx-dp(12),cy-dp(46),dp(8),p);
                c.drawCircle(cx+dp(12),cy-dp(46),dp(8),p);
                p.setStyle(Paint.Style.FILL);
                p.setTextSize(dp(14)); p.setColor(0xff94a6bc);
                c.drawText("单指移动  ·  轻点单击",cx,cy,p);
                c.drawText("双指滚动  ·  轻点右键",cx,cy+dp(26),p);
                c.drawText("长按拖动  ·  三指中键",cx,cy+dp(52),p);
            } else if (count==0) {
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(dp(14)); p.setColor(0xff94a6bc);
                c.drawText("单指移动  ·  双指滚动  ·  长按拖动",cx,cy+dp(5),p);
            }
            for (int i=0;i<count;i++) {
                p.setColor(0x3365e6c1); c.drawCircle(x[i],y[i],dp(31),p);
                p.setColor(ACCENT); c.drawCircle(x[i],y[i],dp(6),p);
            }
        }
    }

    private void preferences() {
        gestures.setSensitivity(prefs.getInt("speed",100)/100f);
        gestures.setNaturalScroll(prefs.getBoolean("natural",true));
        gestures.setDirection(prefs.getInt("turns",0),prefs.getBoolean("reverseX",false),
                prefs.getBoolean("reverseY",false));
        vibrate=prefs.getBoolean("haptic",true);
    }
    private final class Choices extends LinearLayout {
        final TextView[] items;
        Runnable changed;
        int selected;
        Choices(String[] titles, int value) {
            super(MainActivity.this);
            items=new TextView[titles.length];
            for (int i=0;i<titles.length;i++) {
                if (i!=0) addView(new Space(MainActivity.this),dp(5),1);
                final int index=i;
                TextView item=button(titles[i],SURFACE,FG);
                item.setSingleLine();
                item.setAutoSizeTextTypeUniformWithConfiguration(10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
                item.setOnClickListener(v -> { choose(index); if (changed!=null) changed.run(); });
                items[i]=item;
                addView(item,new LinearLayout.LayoutParams(0,dp(46),1));
            }
            choose(value);
        }
        void choose(int value) {
            selected=value;
            for (int i=0;i<items.length;i++) {
                boolean on=i==value;
                items[i].setSelected(on);
                items[i].setBackground(shape(on?ACCENT:BG,11,on?0:BORDER));
                items[i].setTextColor(on?INK:FG);
            }
        }
    }
    private Switch flip(String label,String key) {
        Switch sw=new Switch(this);
        sw.setText(label); sw.setTextSize(15); sw.setTextColor(FG);
        sw.setChecked(prefs.getBoolean(key,false));
        return sw;
    }
    private void showDirections() {
        release();
        LinearLayout panel=column();
        panel.setPadding(dp(18),dp(20),dp(18),dp(10));
        panel.addView(label("调整方向",21,FG,true));
        space(panel,16);
        panel.addView(label("屏幕朝向",15,FG,true));
        space(panel,9);
        TextView hint=label("",13,MUTED,false);
        String[] descriptions={"手机顶部朝上","手机顶部朝左","手机顶部朝下","手机顶部朝右","随手机方向自动旋转"};
        Choices screen=new Choices(new String[]{"竖屏","左横","倒置","右横","自动"},screenChoice());
        panel.addView(screen,-1,-2);
        space(panel,7);
        panel.addView(hint,-1,-2);
        space(panel,19);
        panel.addView(label("指针顺时针旋转",15,FG,true));
        space(panel,9);
        TextView preview=label("",14,ACCENT,true);
        preview.setGravity(Gravity.CENTER);
        preview.setBackground(shape(BG,11,0));
        Switch x=flip("左右反转","reverseX"), y=flip("上下反转","reverseY");
        Choices rotation=new Choices(new String[]{"0°","90°","180°","270°"},
                Math.floorMod(prefs.getInt("turns",0),4));
        panel.addView(rotation,-1,-2);
        panel.addView(x,-1,dp(47));
        panel.addView(y,-1,dp(47));
        panel.addView(preview,-1,dp(46));
        space(panel,9);
        panel.addView(label("指针设置也适用于拖动和双指滚动。",13,MUTED,false));

        Runnable update=() -> {
            hint.setText(descriptions[screen.selected]);
            String[] output={x.isChecked()?"左":"右",y.isChecked()?"上":"下",
                             x.isChecked()?"右":"左",y.isChecked()?"下":"上"};
            int r=rotation.selected;
            preview.setText("右滑向"+output[r]+"     ·     上滑向"+output[(r+3)%4]);
        };
        screen.changed=rotation.changed=update;
        x.setOnCheckedChangeListener((v,on) -> update.run());
        y.setOnCheckedChangeListener((v,on) -> update.run());
        update.run();
        ScrollView scroll=new ScrollView(this);
        scroll.addView(panel,-1,-2);
        directions=new AlertDialog.Builder(this).setView(scroll)
                .setNegativeButton("取消",null)
                .setNeutralButton("恢复默认",null)
                .setPositiveButton("应用",(d,b) -> {
                    release();
                    prefs.edit().putInt("screen",screen.selected).putInt("turns",rotation.selected)
                            .putBoolean("reverseX",x.isChecked()).putBoolean("reverseY",y.isChecked()).apply();
                    preferences();
                    setRequestedOrientation(ORIENTATIONS[screen.selected]);
                }).create();
        directions.show();
        directions.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            screen.choose(0); rotation.choose(0); x.setChecked(false); y.setChecked(false);
            update.run();
        });
        directions.getWindow().setBackgroundDrawable(shape(SURFACE,24,0));
    }
    private void toggle(LinearLayout panel,String text,String key) {
        Switch sw=new Switch(this);
        sw.setText(text); sw.setTextSize(16); sw.setTextColor(FG);
        sw.setChecked(prefs.getBoolean(key,true));
        sw.setOnCheckedChangeListener((v,c) -> {
            prefs.edit().putBoolean(key,c).apply(); preferences();
        });
        panel.addView(sw,-1,dp(54));
    }
    private void showSettings() {
        release();
        LinearLayout panel=column();
        panel.setPadding(dp(23),dp(25),dp(23),dp(12));
        panel.addView(label("触控板设置",21,FG,true));
        space(panel,24);
        TextView speed=label("",16,FG,false);
        panel.addView(speed);
        SeekBar slider=new SeekBar(this);
        slider.setMax(32);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
            public void onProgressChanged(SeekBar s,int at,boolean user) {
                int val=40+at*5;
                speed.setText("指针速度     "+val+"%");
                if (user) { prefs.edit().putInt("speed",val).apply(); preferences(); }
            }
        });
        int speedVal=prefs.getInt("speed",100);
        speed.setText("指针速度     "+speedVal+"%");
        slider.setProgress((speedVal-40)/5);
        panel.addView(slider,-1,dp(52));
        toggle(panel,"自然滚动","natural");
        toggle(panel,"点击振动","haptic");
        if (!address.isEmpty()) {
            space(panel,16);
            panel.addView(label("手机地址   "+address,14,MUTED,false));
        }
        if (paired()) {
            space(panel,22);
            TextView forget=button("取消配对",SURFACE,0xffffac9e);
            forget.setOnClickListener(v ->
                new AlertDialog.Builder(this).setMessage("取消配对后，电脑需要重新核对配对码。")
                    .setPositiveButton("取消配对",(d,b)->{
                        stopServer();
                        synchronized(prefs) { prefs.edit().remove(PadServer.SAVED).apply(); }
                        settings.dismiss(); refresh();
                    }).setNegativeButton("返回",null).show());
            panel.addView(forget,-1,dp(48));
        }
        ScrollView scroll=new ScrollView(this);
        scroll.addView(panel,-1,-2);
        settings = new AlertDialog.Builder(this).setView(scroll).setPositiveButton("完成",null).create();
        settings.show();
        settings.getWindow().setBackgroundDrawable(shape(SURFACE,24,0));
    }
}
