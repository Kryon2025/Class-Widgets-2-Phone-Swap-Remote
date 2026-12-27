package com.kryon.cw2phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 电脑端 state 快照的手机端模型（解析失败时退回 EMPTY，不让界面崩溃）。 */
public final class ScheduleState {
    public static final ScheduleState EMPTY = new ScheduleState();

    public static final class Entry {
        public String id = "";
        public String type = "class";
        public String start = "";
        public String end = "";
        public String name = "";
        public String title = "";
        public String subjectName = "";
        public String subjectId = "";
        public String color = "";
        public String teacher = "";
        public String location = "";
        public String status = "upcoming";   // current / next / upcoming / done
        public int startMin = 0;
        public int endMin = 0;

        public boolean isActivity() { return "activity".equals(type); }
        public boolean isDone() { return "done".equals(status); }
        public boolean isCurrent() { return "current".equals(status); }
        public boolean isNext() { return "next".equals(status); }
    }

    public static final class Subject {
        public String id = "";
        public String name = "";
        public String color = "";
        public String teacher = "";
        public String location = "";
    }

    public static final class DayInfo {
        public String date = "";
        public int weekday = 0;
        public String weekdayName = "";
        public int rescheduledTo = 0;
        public int effectiveWeekday = 0;
        public String effectiveWeekdayName = "";
        public boolean isToday = false;
    }

    public String date = "";
    public int weekday = 0;
    public String weekdayName = "";
    public int effectiveWeekday = 0;
    public String effectiveWeekdayName = "";
    public int effectiveWeekOfCycle = 0;
    public int cycleWeek = 0;
    public int absoluteWeek = 0;
    public int maxWeekCycle = 1;
    public String source = "normal";        // normal / reschedule / temporary
    public int rescheduledTo = 0;
    public boolean temporary = false;
    public boolean pickerActive = false;
    public boolean hasSwaps = false;

    public final List<Entry> entries = new ArrayList<>();
    public final List<DayInfo> days = new ArrayList<>();
    public final List<Subject> subjects = new ArrayList<>();
    public final Map<String, String> subjectColors = new HashMap<>();

    public String currentId = "";
    public String currentName = "";
    public double currentProgress = 0;
    public String nextId = "";
    public String nextName = "";
    public String hostName = "";
    public String serverVersion = "";
    public double minuteOfDay = -1;
    public long epochSeconds = 0;

    public Entry findEntry(String id) {
        if (id == null) return null;
        for (Entry e : entries) {
            if (id.equals(e.id)) return e;
        }
        return null;
    }

    public Subject findSubject(String id) {
        if (id == null) return null;
        for (Subject s : subjects) {
            if (id.equals(s.id)) return s;
        }
        return null;
    }

    public int entryOrdinal(String id) {
        if (id == null) return 0;
        for (int i = 0; i < entries.size(); i++) {
            if (id.equals(entries.get(i).id)) return i + 1;
        }
        return 0;
    }

    public static ScheduleState fromJson(JSONObject root) {
        ScheduleState s = new ScheduleState();
        if (root == null) return s;
        try {
            JSONObject today = root.optJSONObject("today");
            if (today != null) {
                s.date = today.optString("date", "");
                s.weekday = today.optInt("weekday", 0);
                s.weekdayName = today.optString("weekdayName", "");
                s.effectiveWeekday = today.optInt("effectiveWeekday", 0);
                s.effectiveWeekdayName = today.optString("effectiveWeekdayName", "");
                s.effectiveWeekOfCycle = today.optInt("effectiveWeekOfCycle", 0);
                s.cycleWeek = today.optInt("cycleWeek", 0);
                s.absoluteWeek = today.optInt("absoluteWeek", 0);
                s.maxWeekCycle = Math.max(1, today.optInt("maxWeekCycle", 1));
                s.source = today.optString("source", "normal");
                s.rescheduledTo = today.optInt("rescheduledTo", 0);
                s.temporary = today.optBoolean("temporary", false);
                s.pickerActive = today.optBoolean("pickerActive", false);
                s.hasSwaps = today.optBoolean("hasSwaps", false);
                JSONArray arr = today.optJSONArray("entries");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        Entry e = new Entry();
                        e.id = o.optString("id", "");
                        e.type = o.optString("type", "class");
                        e.start = o.optString("start", "");
                        e.end = o.optString("end", "");
                        e.name = o.optString("name", "");
                        e.title = o.optString("title", "");
                        e.subjectName = o.optString("subjectName", "");
                        e.subjectId = o.optString("subjectId", "");
                        e.color = o.optString("color", "");
                        e.teacher = o.optString("teacher", "");
                        e.location = o.optString("location", "");
                        e.status = o.optString("status", "upcoming");
                        e.startMin = o.optInt("startMin", 0);
                        e.endMin = o.optInt("endMin", 0);
                        s.entries.add(e);
                    }
                }
            }
            JSONObject cur = root.optJSONObject("current");
            if (cur != null) {
                s.currentId = cur.optString("id", "");
                s.currentName = cur.optString("name", "");
                s.currentProgress = cur.optDouble("progress", 0);
            }
            JSONObject next = root.optJSONObject("next");
            if (next != null) {
                s.nextId = next.optString("id", "");
                s.nextName = next.optString("name", "");
            }
            JSONArray days = root.optJSONArray("days");
            if (days != null) {
                for (int i = 0; i < days.length(); i++) {
                    JSONObject o = days.optJSONObject(i);
                    if (o == null) continue;
                    DayInfo d = new DayInfo();
                    d.date = o.optString("date", "");
                    d.weekday = o.optInt("weekday", 0);
                    d.weekdayName = o.optString("weekdayName", "");
                    d.rescheduledTo = o.optInt("rescheduledTo", 0);
                    d.effectiveWeekday = o.optInt("effectiveWeekday", 0);
                    d.effectiveWeekdayName = o.optString("effectiveWeekdayName", "");
                    d.isToday = o.optBoolean("isToday", false);
                    s.days.add(d);
                }
            }
            JSONArray subjects = root.optJSONArray("subjects");
            if (subjects != null) {
                for (int i = 0; i < subjects.length(); i++) {
                    JSONObject o = subjects.optJSONObject(i);
                    if (o == null) continue;
                    s.subjectColors.put(o.optString("id", ""), o.optString("color", ""));
                    Subject sub = new Subject();
                    sub.id = o.optString("id", "");
                    sub.name = o.optString("name", "");
                    sub.color = o.optString("color", "");
                    sub.teacher = o.optString("teacher", "");
                    sub.location = o.optString("location", "");
                    if (!sub.id.isEmpty()) s.subjects.add(sub);
                }
            }
            JSONObject server = root.optJSONObject("server");
            if (server != null) {
                s.hostName = server.optString("host", "");
                s.serverVersion = server.optString("version", "");
                s.minuteOfDay = server.optDouble("minuteOfDay", -1);
                s.epochSeconds = server.optLong("epoch", 0);
            }
        } catch (Exception ignored) {
            // 畸形快照：保留已解析的部分
        }
        return s;
    }

    public static String weekdayName(int weekday) {
        switch (weekday) {
            case 1: return "周一";
            case 2: return "周二";
            case 3: return "周三";
            case 4: return "周四";
            case 5: return "周五";
            case 6: return "周六";
            case 7: return "周日";
            default: return "--";
        }
    }
}
