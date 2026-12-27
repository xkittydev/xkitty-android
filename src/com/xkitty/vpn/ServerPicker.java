package com.xkitty.vpn;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Collections;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ServerPicker {
    interface Selection { void select(Profile profile); }
    private static final int PAPER=0xfffdfdfe, INK=0xff101426, MUTED=0xff465f78, BLUE=0xff162dae;
    private final Activity host;
    private final Store.Snapshot data;
    private final Selection selection;
    private final Map<String,TcpLatency.Result> cache;
    private final Map<String,TextView> chips=new HashMap<>();
    private final Map<String,String> labels=new HashMap<>();
    private final Set<String> pending=new HashSet<>();
    private TextView all, hint, refreshSubscription, subscriptionStatus;
    private View refreshAction;
    private TcpLatency.Batch batch;
    private int generation, total;

    ServerPicker(Activity host,Store.Snapshot data,Map<String,TcpLatency.Result> cache,Selection selection) {
        this.host=host;this.data=data;this.cache=cache;this.selection=selection;
    }

    private boolean alive;
    static String countText(int n) {
        int a=n%10,b=n%100;
        return n+" "+(b>=11&&b<=14?"профилей":a==1?"профиль":a>=2&&a<=4?"профиля":"профилей");
    }
    boolean shows(Store.Snapshot snapshot) { return data == snapshot; }

    View embedded() {
        alive = true;
        ScrollView scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout shell = column();
        shell.setPadding(dp(16), dp(3), dp(16), dp(10));
        scroll.addView(shell);

        TextView title = text("Серверы", 44, INK, true);
        title.setTypeface(SkyTypeface.display(host));
        title.getPaint().setTextSkewX(-.15f);
        title.setLetterSpacing(-.035f);
        title.setPadding(dp(7), 0, 0, dp(4));
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        shell.addView(title);
        TextView count = text(countText(data.profiles.size()), 15, INK, false);
        count.setPadding(dp(7), 0, 0, dp(7));
        shell.addView(count);

        LinearLayout controls = row();
        controls.setBackground(shape(PAPER, 14));
        controls.setPadding(dp(13), dp(4), dp(8), dp(4));
        controls.addView(new SkyArt.Glyph(host, "gauge", INK), new LinearLayout.LayoutParams(dp(25), dp(25)));
        LinearLayout caption = column();
        caption.setPadding(dp(9), 0, dp(5), 0);
        caption.addView(text("TCP-пинг", 16, INK, true));
        hint = text("", 11, MUTED, false);
        hint.setPadding(0, dp(2), 0, 0);
        caption.addView(hint);
        controls.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
        all = action("Проверить все", 16, BLUE, 0xffc4e7fc);
        all.setPadding(dp(11), 0, dp(11), 0);
        ((android.widget.Button) all).setMinHeight(dp(32));
        all.setMinimumHeight(dp(32));
        controls.setMinimumHeight(dp(46));
        all.setOnClickListener(v -> {
            if (!pending.isEmpty()) { cancel(); refresh(); }
            else start(data.profiles);
        });
        controls.addView(all, new LinearLayout.LayoutParams(-2, -2));
        section(shell, controls, 7);

        Map<String, List<Profile>> byLocation = new LinkedHashMap<>();
        Map<String, ProfilePresentation> presentations = new HashMap<>();
        for (Profile profile : data.profiles) {
            ProfilePresentation info = new ProfilePresentation(profile);
            presentations.put(profile.id, info);
            byLocation.computeIfAbsent(info.location, key -> new ArrayList<>()).add(profile);
        }
        Profile selected = data.selected();
        for (List<Profile> profiles : byLocation.values()) {
            profiles.sort(java.util.Comparator.comparingInt(p -> transportOrder(presentations.get(p.id).transport)));
            group(shell, profiles, presentations, selected);
        }

        if (!data.url.isEmpty()) {
            LinearLayout status = column();
            LinearLayout update = row();
            update.setMinimumHeight(dp(48));
            update.setGravity(Gravity.CENTER);
            update.setBackground(ripple(Color.TRANSPARENT));
            update.addView(new SkyArt.Glyph(host, "refresh", BLUE), new LinearLayout.LayoutParams(dp(22), dp(22)));
            refreshSubscription = text("Обновить подписку", 16, BLUE, true);
            refreshSubscription.setPadding(dp(8), 0, 0, 0);
            update.addView(refreshSubscription);
            update.setFocusable(true);
            update.setOnClickListener(v -> SubscriptionUpdates.refresh(host));
            refreshAction = update;
            status.addView(update, new LinearLayout.LayoutParams(-1, -2));
            subscriptionStatus = text("", 12, MUTED, false);
            subscriptionStatus.setGravity(Gravity.CENTER);
            subscriptionStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            status.addView(subscriptionStatus);
            section(shell, status, 5);
            updateSubscriptionControls();
        }
        refresh();
        return scroll;
    }

    private static int transportOrder(String transport) {
        switch (transport) {
            case "TCP": return 0;
            case "XHTTP": return 1;
            case "gRPC": return 2;
            default: return 3;
        }
    }

    private void group(LinearLayout shell, List<Profile> profiles,
                       Map<String, ProfilePresentation> presentations, Profile selected) {
        ProfilePresentation location = presentations.get(profiles.get(0).id);
        LinearLayout card = column();
        card.setBackground(shape(PAPER, 14));
        card.setClipToOutline(true);
        LinearLayout header = row();
        header.setBackground(ripple(Color.TRANSPARENT));
        header.setPadding(dp(13), dp(4), dp(13), dp(4));
        header.setMinimumHeight(dp(38));
        header.addView(new ServerFlag(host, location.mark), new LinearLayout.LayoutParams(dp(29), dp(29)));
        TextView name = text(location.location, 20, INK, true);
        name.setPadding(dp(12), 0, dp(7), 0);
        header.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        SkyArt.Glyph arrow = new SkyArt.Glyph(host, "right", INK);
        header.addView(arrow, new LinearLayout.LayoutParams(dp(19), dp(19)));
        card.addView(header);

        LinearLayout variants = column();
        boolean current = selected != null && profiles.stream().anyMatch(p -> p.id.equals(selected.id));
        variants.setVisibility(current ? View.VISIBLE : View.GONE);
        arrow.setRotation(current ? -90 : 0);
        header.setContentDescription(location.location);
        header.setFocusable(true);
        header.setOnClickListener(v -> {
            boolean open = variants.getVisibility() != View.VISIBLE;
            variants.setVisibility(open ? View.VISIBLE : View.GONE);
            arrow.setRotation(open ? -90 : 0);
        });
        for (Profile profile : profiles) {
            if (variants.getChildCount() != 0) {
                LinearLayout.LayoutParams separator = new LinearLayout.LayoutParams(-1, dp(1));
                separator.setMargins(dp(55), 0, dp(13), 0);
                variants.addView(divider(), separator);
            }
            boolean chosen = selected != null && profile.id.equals(selected.id);
            variants.addView(variant(profile, presentations.get(profile.id), chosen));
        }
        card.addView(variants);
        section(shell, card, 6);
    }

    private View variant(Profile profile, ProfilePresentation info, boolean current) {
        if (profile.autoSelection() && profile.xray != null && profile.xray.proxyCount > 1)
            cache.put(profile.id, TcpLatency.Result.of(TcpLatency.Status.GROUP));
        labels.put(profile.id, info.name + ", " + info.detail);
        LinearLayout row = row();
        row.setPadding(0, 0, dp(7), 0);

        LinearLayout choose = row();
        choose.setMinimumHeight(dp(39));
        choose.setPadding(dp(15), dp(5), 0, dp(5));
        choose.setBackground(ripple(Color.TRANSPARENT));
        choose.setFocusable(true);
        choose.setSelected(current);
        choose.setContentDescription(labels.get(profile.id) + (current ? ", выбран" : ""));
        choose.setOnClickListener(v -> { dismiss(); selection.select(profile); });
        GradientDrawable indicator = shape(current ? 0xffbbff44 : Color.TRANSPARENT, 20);
        if (!current) indicator.setStroke(dp(1.5f), 0xffa4adb6);
        SkyArt.Glyph checked = new SkyArt.Glyph(host, current ? "check" : "", INK);
        checked.setBackground(indicator);
        choose.addView(checked, new LinearLayout.LayoutParams(dp(22), dp(22)));

        LinearLayout copy = column();
        copy.setPadding(dp(12), 0, dp(4), 0);
        String display = info.location.equals("xKitty LTE") || info.name.endsWith("XMC") ? info.name :
                info.mark.equals("AUTO") ? "Автовыбор" : info.transport.isEmpty() ? info.name : info.transport;
        copy.addView(text(display, 18, INK, true));
        if (info.detail.split(" / ").length > 2) {
            copy.addView(text(info.detail, 11, MUTED, false));
        }
        choose.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(choose, new LinearLayout.LayoutParams(0, -2, 1));

        TextView protocol = text(info.transport, 14, MUTED, false);
        protocol.setMaxWidth(dp(62));
        protocol.setSingleLine();
        protocol.setEllipsize(android.text.TextUtils.TruncateAt.END);
        protocol.setContentDescription(info.detail);
        row.addView(protocol);
        TextView ping = action("—", 15, BLUE, Color.TRANSPARENT);
        ping.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ping.setPadding(0, 0, dp(6), 0);
        ((android.widget.Button) ping).setMinHeight(dp(39));
        ping.setMinimumHeight(dp(39));
        chips.put(profile.id, ping);
        ping.setOnClickListener(v -> start(Collections.singletonList(profile)));
        row.addView(ping, new LinearLayout.LayoutParams(dp(70), -2));
        return row;
    }

    private void section(LinearLayout shell, View item, int top) {
        LinearLayout.LayoutParams dimensions = new LinearLayout.LayoutParams(-1, -2);
        dimensions.topMargin = dp(top);
        shell.addView(item, dimensions);
    }

    private View divider(){View v=new View(host);v.setBackgroundColor(0xffe2e9ed);return v;}
    void updateSubscriptionControls() {
        if (refreshSubscription == null) return;
        boolean busy = SubscriptionUpdates.busy();
        refreshAction.setEnabled(!busy);
        String label = busy ? "Обновляем подписку…" : "Обновить подписку";
        refreshSubscription.setText(label);
        refreshAction.setContentDescription(label);
        String message = SubscriptionUpdates.message();
        subscriptionStatus.setText(message);
        subscriptionStatus.setTextColor(SubscriptionUpdates.hasError() ? 0xff914620 : MUTED);
        subscriptionStatus.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }
    void dismiss(){ alive=false;cancel(); }
    private void start(List<Profile> profiles) {
        if(!pending.isEmpty() || profiles.isEmpty())return;
        final int request=++generation;
        List<Profile> targets=new ArrayList<>();
        for(Profile p:profiles)if(canProbe(p.id)) { targets.add(p);pending.add(p.id); }
        if(targets.isEmpty())return;
        total=pending.size();refresh();
        // Always post, even when the backend finishes immediately for a local group.
        android.os.Handler ui=new android.os.Handler(android.os.Looper.getMainLooper());
        batch=TcpLatency.run(targets,ui::post,(id,result)->{
            if(request!=generation || !alive || !pending.remove(id))return;
            cache.put(id,result);updateChip(id);
            if(pending.isEmpty()) {batch=null;refresh();}
            else updateHeader();
        });
    }
    private void cancel(){generation++;if(batch!=null)batch.cancel();batch=null;pending.clear();}
    private void refresh(){updateHeader();for(String id:chips.keySet())updateChip(id);}
    private void updateHeader(){
        boolean busy=!pending.isEmpty();
        all.setText(busy?"Остановить":"Проверить все");
        all.setContentDescription(busy?"Остановить проверку":"Проверить все по TCP");
        boolean available=false;for(String id:chips.keySet())if(canProbe(id)){available=true;break;}
        all.setEnabled(busy || available);
        hint.setText(busy ? "Проверено " + (total-pending.size()) + " из " + total :
                total > 0 && available ? "Замеры завершены" : available ? "" : "Нет адресов для замера");
        hint.setVisibility(hint.length() == 0 ? View.GONE : View.VISIBLE);
    }
    private boolean canProbe(String id){
        TcpLatency.Result r=cache.get(id);return r==null ||
                (r.status!=TcpLatency.Status.GROUP && r.status!=TcpLatency.Status.UNSUPPORTED);
    }
    private void updateChip(String id){
        TextView v=chips.get(id);TcpLatency.Result r=cache.get(id);
        String label="—";int color=MUTED;
        if(pending.contains(id)) {label="…";color=BLUE;}
        else if(r!=null) {
            switch(r.status) {
                case OK: label=r.millis+" мс";color=INK;break;
                case TIMEOUT: label="Тайм-аут";color=0xff914620;break;
                case FAILED: label="Недоступен";color=0xff914620;break;
                case GROUP: label=labels.get(id).toLowerCase(java.util.Locale.ROOT).contains("auto server")?"Авто":"—";break;
                case UNSUPPORTED: label="Нет TCP";break;
            }
        }
        boolean canProbe=canProbe(id);
        v.setText(label);v.setTextColor(color);v.setEnabled(canProbe && pending.isEmpty());
        v.setContentDescription(canProbe?"Проверить по TCP: "+labels.get(id)+". "+
            (label.equals("—")?"Ещё не проверен":label.equals("…")?"Идёт проверка":label):
            labels.get(id)+". "+(r.status==TcpLatency.Status.GROUP?"Нет адреса для замера":"TCP-проверка недоступна"));
    }
    private int dp(float v){return Math.round(v*host.getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(host);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(host);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView text(String value,int sp,int fg,boolean bold){
        TextView t=new TextView(host);t.setText(value);t.setTextSize(sp);t.setTextColor(fg);t.setIncludeFontPadding(false);
        if(bold)t.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));return t;
    }
    private GradientDrawable shape(int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
    }
    private RippleDrawable ripple(int fill){return new RippleDrawable(ColorStateList.valueOf(0x22086895),shape(fill,12),shape(Color.WHITE,12));}
    private TextView action(String label,int size,int fg,int bg){
        android.widget.Button b=new android.widget.Button(host);b.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));b.setTextSize(size);b.setTextColor(fg);b.setText(label);
        b.setAllCaps(false);b.setMinimumWidth(0);b.setMinWidth(0);b.setStateListAnimator(null);
        b.setIncludeFontPadding(false);b.setPadding(dp(2),0,dp(2),0);b.setBackground(ripple(bg));
        b.setGravity(Gravity.CENTER);b.setMinimumHeight(dp(48));b.setFocusable(true);return b;
    }
}
