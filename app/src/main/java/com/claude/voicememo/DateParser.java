package com.claude.voicememo;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 메모 문장에서 한국어 날짜·시간 표현을 찾아낸다.
 * 예: "내일 오후 3시", "12월 5일 10시 반", "다음주 화요일 14:30", "모레 저녁", "2시간 후", "25일 아침 9시"
 */
final class DateParser {
    static final class Result {
        Calendar cal;
        boolean hasDate, hasTime;
        String dateText = "", timeText = "";

        String matched() {
            return (dateText + " " + timeText).trim();
        }
    }

    private static final Pattern YMD = Pattern.compile("(\\d{4})\\s*[년.\\-/]\\s*(\\d{1,2})\\s*[월.\\-/]\\s*(\\d{1,2})\\s*일?");
    private static final Pattern MD = Pattern.compile("(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일");
    private static final Pattern SLASH = Pattern.compile("(?<![\\d/:])(\\d{1,2})/(\\d{1,2})(?![\\d/])");
    private static final Pattern REL_DAY = Pattern.compile("(글피|내일\\s*모레|모레|내일|오늘|금일)");
    private static final Pattern N_AFTER = Pattern.compile("(\\d{1,3})\\s*(일|주|개월|달)\\s*(후|뒤)");
    private static final Pattern WEEKDAY = Pattern.compile("(다다음\\s*주|다음\\s*주|담주|이번\\s*주|금주)?\\s*([월화수목금토일])요일");
    private static final Pattern DAY_ONLY = Pattern.compile("(다음\\s*달|담달|이번\\s*달)?\\s*(?<![\\d월])(\\d{1,2})\\s*일(?!\\s*(?:동안|간|째|후|뒤|전|부터|까지))");
    private static final Pattern NEXT_WEEK_ONLY = Pattern.compile("(다음\\s*주|담주)");

    private static final Pattern H_AFTER = Pattern.compile("(\\d{1,3})\\s*(시간|분)\\s*(후|뒤)");
    private static final Pattern HOUR = Pattern.compile("(오전|오후|아침|점심|낮|저녁|밤|새벽)?\\s*(\\d{1,2})\\s*시(?!간)\\s*(?:(\\d{1,2})\\s*분|(반))?");
    private static final Pattern HHMM = Pattern.compile("(오전|오후|아침|저녁|밤|새벽)?\\s*(?<![\\d:])([01]?\\d|2[0-3]):([0-5]\\d)(?![\\d:])");
    private static final Pattern NOON = Pattern.compile("(정오|자정)");
    private static final Pattern PERIOD = Pattern.compile("(아침|점심|저녁|밤|새벽)");

    private DateParser() {}

    static Result parse(String text, Calendar now) {
        if (text == null) return null;
        String t = text.replaceAll("\\s+", " ");
        Result r = new Result();
        Calendar d = (Calendar) now.clone();
        d.set(Calendar.HOUR_OF_DAY, 0);
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        Calendar today = (Calendar) d.clone();

        // ---- 시간 상대 표현 (2시간 후, 30분 뒤) : 날짜까지 결정됨 ----
        Matcher m = H_AFTER.matcher(t);
        if (m.find()) {
            Calendar c = (Calendar) now.clone();
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            c.add("시간".equals(m.group(2)) ? Calendar.HOUR_OF_DAY : Calendar.MINUTE, Integer.parseInt(m.group(1)));
            r.cal = c;
            r.hasDate = r.hasTime = true;
            r.timeText = m.group();
            return r;
        }

        // ---- 날짜 ----
        if ((m = YMD.matcher(t)).find() && setDate(d, Integer.parseInt(m.group(1)), toInt(m.group(2)), toInt(m.group(3)))) {
            r.hasDate = true;
        } else if (((m = MD.matcher(t)).find() || (m = SLASH.matcher(t)).find())
                && setDate(d, d.get(Calendar.YEAR), toInt(m.group(1)), toInt(m.group(2)))) {
            if (d.before(today)) d.add(Calendar.YEAR, 1);
            r.hasDate = true;
        } else if ((m = REL_DAY.matcher(t)).find()) {
            String w = m.group(1).replace(" ", "");
            int add = w.equals("내일") ? 1 : (w.equals("모레") || w.equals("내일모레")) ? 2 : w.equals("글피") ? 3 : 0;
            d.add(Calendar.DAY_OF_MONTH, add);
            r.hasDate = true;
        } else if ((m = N_AFTER.matcher(t)).find()) {
            int n = toInt(m.group(1));
            String u = m.group(2);
            if (u.equals("일")) d.add(Calendar.DAY_OF_MONTH, n);
            else if (u.equals("주")) d.add(Calendar.DAY_OF_MONTH, 7 * n);
            else d.add(Calendar.MONTH, n);
            r.hasDate = true;
        } else if ((m = WEEKDAY.matcher(t)).find()) {
            int target = "월화수목금토일".indexOf(m.group(2).charAt(0)); // 0=월
            int cur = (today.get(Calendar.DAY_OF_WEEK) + 5) % 7;    // 0=월
            String pre = m.group(1) == null ? "" : m.group(1).replace(" ", "");
            int add;
            if (pre.equals("다음주") || pre.equals("담주")) add = 7 - cur + target;
            else if (pre.equals("다다음주")) add = 14 - cur + target;
            else if (pre.equals("이번주") || pre.equals("금주")) add = target - cur;
            else add = (target - cur + 7) % 7;
            d.add(Calendar.DAY_OF_MONTH, add);
            r.hasDate = true;
        } else if ((m = DAY_ONLY.matcher(t)).find()) {
            int day = toInt(m.group(2));
            String pre = m.group(1) == null ? "" : m.group(1).replace(" ", "");
            Calendar c = (Calendar) today.clone();
            if (pre.equals("다음달") || pre.equals("담달")) c.add(Calendar.MONTH, 1);
            if (setDate(c, c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, day)) {
                if (pre.isEmpty() && c.before(today)) {
                    c = (Calendar) today.clone();
                    c.add(Calendar.MONTH, 1);
                    if (!setDate(c, c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, day)) c = null;
                }
                if (c != null) {
                    d = c;
                    r.hasDate = true;
                }
            }
        } else if ((m = NEXT_WEEK_ONLY.matcher(t)).find()) {
            int cur = (today.get(Calendar.DAY_OF_WEEK) + 5) % 7;
            d.add(Calendar.DAY_OF_MONTH, 7 - cur); // 다음 주 월요일
            r.hasDate = true;
        }
        if (r.hasDate) r.dateText = m.group().trim();

        // ---- 시간 ----
        int hour = -1, min = 0;
        if ((m = HOUR.matcher(t)).find()) {
            hour = toInt(m.group(2));
            if (m.group(3) != null) min = toInt(m.group(3));
            else if (m.group(4) != null) min = 30;
            hour = adjust(m.group(1), hour);
            r.timeText = m.group().trim();
        } else if ((m = HHMM.matcher(t)).find()) {
            hour = toInt(m.group(2));
            min = toInt(m.group(3));
            if (m.group(1) != null) hour = adjust(m.group(1), hour);
            r.timeText = m.group().trim();
        } else if ((m = NOON.matcher(t)).find()) {
            hour = m.group(1).equals("정오") ? 12 : 0;
            r.timeText = m.group(1);
        } else if ((m = PERIOD.matcher(t)).find()) {
            String p = m.group(1);
            hour = p.equals("아침") ? 8 : p.equals("점심") ? 12 : p.equals("저녁") ? 19 : p.equals("밤") ? 21 : 6;
            r.timeText = p;
        }
        if (hour > 23 || min > 59) hour = -1;
        if (hour >= 0) r.hasTime = true;
        else r.timeText = "";

        if (!r.hasDate && !r.hasTime) return null;
        d.set(Calendar.HOUR_OF_DAY, r.hasTime ? hour : 0);
        d.set(Calendar.MINUTE, r.hasTime ? min : 0);
        if (r.hasTime && !r.hasDate && !d.after(now)) d.add(Calendar.DAY_OF_MONTH, 1);
        r.cal = d;
        return r;
    }

    /** 오전/오후 등 수식어와 한국어 관습(1~6시는 보통 오후)으로 24시간제로 바꾼다. */
    private static int adjust(String period, int h) {
        if (h > 23) return h;
        if (period == null) return (h >= 1 && h <= 6) ? h + 12 : h;
        if (period.equals("오후") || period.equals("저녁") || period.equals("밤")) {
            if (h < 12) h += 12;
            if (period.equals("밤") && h == 24) h = 0;
        } else if (period.equals("낮") || period.equals("점심")) {
            if (h >= 1 && h <= 6) h += 12;
        } else { // 오전, 아침, 새벽
            if (h == 12) h = 0;
        }
        return h;
    }

    private static boolean setDate(Calendar c, int y, int mo, int day) {
        if (mo < 1 || mo > 12 || day < 1) return false;
        Calendar probe = (Calendar) c.clone();
        probe.set(Calendar.DAY_OF_MONTH, 1);
        probe.set(Calendar.YEAR, y);
        probe.set(Calendar.MONTH, mo - 1);
        if (day > probe.getActualMaximum(Calendar.DAY_OF_MONTH)) return false;
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.YEAR, y);
        c.set(Calendar.MONTH, mo - 1);
        c.set(Calendar.DAY_OF_MONTH, day);
        return true;
    }

    private static int toInt(String s) {
        return Integer.parseInt(s.trim());
    }
}
