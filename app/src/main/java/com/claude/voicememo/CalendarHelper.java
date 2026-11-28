package com.claude.voicememo;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.provider.CalendarContract;
import android.widget.DatePicker;
import android.widget.TimePicker;
import android.widget.Toast;

import java.util.Calendar;

/** 날짜·시간을 고른 뒤 메모 내용으로 캘린더 앱의 일정 추가 화면을 연다. */
final class CalendarHelper {
    private static final int DIALOG = android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;

    private CalendarHelper() {}

    static void register(final Activity a, final String title, final String body) {
        String all = (title == null ? "" : title) + "\n" + (body == null ? "" : body);
        final DateParser.Result r = DateParser.parse(all, Calendar.getInstance());
        if (r == null) {
            pickManually(a, title, body);
            return;
        }
        String when = new java.text.SimpleDateFormat(r.hasTime ? "yyyy년 M월 d일 (E) a h:mm" : "yyyy년 M월 d일 (E)",
                java.util.Locale.KOREA).format(r.cal.getTime()) + (r.hasTime ? "" : "  · 종일");
        new AlertDialog.Builder(a, DIALOG)
                .setTitle("📅 일정 시간을 찾았어요")
                .setMessage("메모의 \"" + r.matched() + "\" 을(를) 인식했어요.\n\n" + when + "\n\n이 시간으로 등록할까요?")
                .setPositiveButton("등록", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { open(a, r.cal, !r.hasTime, title, body); }
                })
                .setNeutralButton("직접 선택", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { pickManually(a, title, body); }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private static void pickManually(final Activity a, final String title, final String body) {
        final Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, 1);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        DatePickerDialog dp = new DatePickerDialog(a, DIALOG, new DatePickerDialog.OnDateSetListener() {
            public void onDateSet(DatePicker v, int y, int m, int d) {
                c.set(y, m, d);
                pickTime(a, c, title, body);
            }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        dp.setTitle("일정 날짜 선택");
        dp.show();
    }

    private static void pickTime(final Activity a, final Calendar c, final String title, final String body) {
        new AlertDialog.Builder(a, DIALOG)
                .setTitle("시간 설정")
                .setItems(new String[]{"시간 지정", "종일 일정"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 1) {
                            open(a, c, true, title, body);
                            return;
                        }
                        new TimePickerDialog(a, DIALOG, new TimePickerDialog.OnTimeSetListener() {
                            public void onTimeSet(TimePicker v, int hh, int mm) {
                                c.set(Calendar.HOUR_OF_DAY, hh);
                                c.set(Calendar.MINUTE, mm);
                                open(a, c, false, title, body);
                            }
                        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), false).show();
                    }
                }).show();
    }

    private static void open(Activity a, Calendar c, boolean allDay, String title, String body) {
        String t = title == null ? "" : title.trim();
        String b = body == null ? "" : body.trim();
        if (t.isEmpty()) {
            int nl = b.indexOf('\n');
            t = b.isEmpty() ? "메모 일정" : (nl > 0 ? b.substring(0, nl) : b);
            if (t.length() > 50) t = t.substring(0, 50);
        }
        long begin = c.getTimeInMillis();
        Intent i = new Intent(Intent.ACTION_INSERT);
        i.setData(CalendarContract.Events.CONTENT_URI);
        i.putExtra(CalendarContract.Events.TITLE, t);
        i.putExtra(CalendarContract.Events.DESCRIPTION, b);
        i.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay);
        i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin);
        i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME,
                allDay ? begin + 24L * 3600 * 1000 : begin + 3600L * 1000);
        try {
            a.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(a, "캘린더 앱을 찾을 수 없습니다.", Toast.LENGTH_LONG).show();
        }
    }
}
