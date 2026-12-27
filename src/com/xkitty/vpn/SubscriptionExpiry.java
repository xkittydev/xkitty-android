package com.xkitty.vpn;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

final class SubscriptionExpiry {
    static final long UNKNOWN = -1;
    private static final long DAY = 86_400_000L;
    private static final Locale RUSSIAN = new Locale("ru", "RU");

    enum Tone { NORMAL, SOON, EXPIRED }

    final String title;
    final String detail;
    final Tone tone;
    final long changesAt;

    private SubscriptionExpiry(String title, String detail, Tone tone, long changesAt) {
        this.title = title;
        this.detail = detail;
        this.tone = tone;
        this.changesAt = changesAt;
    }

    static long fromHeader(String userInfo) {
        if (userInfo == null) return UNKNOWN;
        for (String field : userInfo.split(";")) {
            int equals = field.indexOf('=');
            if (equals < 0 || !field.substring(0, equals).trim().equalsIgnoreCase("expire")) continue;
            String value = field.substring(equals + 1).trim();
            if (!value.matches("[0-9]{1,12}")) return UNKNOWN;
            long seconds = Long.parseLong(value);
            return seconds <= 253_402_300_799L ? seconds * 1000 : UNKNOWN;
        }
        return UNKNOWN;
    }

    static SubscriptionExpiry describe(long expiry, long now, TimeZone zone) {
        if (expiry <= 0) return new SubscriptionExpiry("Подписка",
                expiry == 0 ? "Бессрочная" : "Срок не указан", Tone.NORMAL, 0);

        Calendar today = Calendar.getInstance(zone, RUSSIAN);
        today.setTimeInMillis(now);
        Calendar end = (Calendar) today.clone();
        end.setTimeInMillis(expiry);
        SimpleDateFormat formatter = new SimpleDateFormat(
                end.get(Calendar.YEAR) == today.get(Calendar.YEAR) ? "d MMMM" : "d MMMM yyyy", RUSSIAN);
        formatter.setTimeZone(zone);
        String date = formatter.format(new Date(expiry));
        if (expiry <= now) return new SubscriptionExpiry("Подписка истекла", date, Tone.EXPIRED, 0);

        long days = Math.floorDiv(expiry + zone.getOffset(expiry), DAY) -
                Math.floorDiv(now + zone.getOffset(now), DAY);
        String detail = days == 0 ? "Истекает сегодня" : days == 1 ? "Истекает завтра" :
                "Осталось " + days + " " + dayWord(days);
        today.add(Calendar.DAY_OF_MONTH, 1);
        today.set(Calendar.HOUR_OF_DAY, 0);
        today.set(Calendar.MINUTE, 0);
        today.set(Calendar.SECOND, 0);
        today.set(Calendar.MILLISECOND, 0);
        return new SubscriptionExpiry("Подписка до " + date, detail, days <= 3 ? Tone.SOON : Tone.NORMAL,
                Math.min(expiry, today.getTimeInMillis()));
    }

    private static String dayWord(long days) {
        if (days % 100 >= 11 && days % 100 <= 14) return "дней";
        long last = days % 10;
        if (last == 1) return "день";
        return last >= 2 && last <= 4 ? "дня" : "дней";
    }
}
