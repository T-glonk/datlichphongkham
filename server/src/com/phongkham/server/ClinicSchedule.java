package com.phongkham.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class ClinicSchedule {
    static final List<JSONObject> availability = new ArrayList<>();
    static final List<JSONObject> assignments = new ArrayList<>();
    private static final Set<String> SHIFTS = Set.of("AM", "PM");

    private ClinicSchedule() {}

    static void seed(LocalDate today, List<JSONObject> doctors) {
        for (int day = 0; day < 15; day++) {
            String date = today.plusDays(day).toString();
            for (JSONObject doctor : doctors) {
                int doctorId = doctor.optInt("id");
                for (String shift : List.of("AM", "PM")) {
                    availability.add(new JSONObject().put("doctorId", doctorId).put("date", date)
                            .put("shift", shift).put("available", true));
                    if (doctorId > 5) continue;
                    assignments.add(new JSONObject().put("id", nextAssignmentId()).put("doctorId", doctorId)
                            .put("date", date).put("shift", shift).put("room", "P10" + doctorId)
                            .put("type", "CLINIC").put("capacity", 3));
                }
            }
        }
    }

    static JSONObject list(String date, int doctorId) {
        JSONArray result = new JSONArray();
        JSONArray free = new JSONArray();
        for (JSONObject row : assignments) {
            if (date.equals(row.optString("date")) && (doctorId == 0 || doctorId == row.optInt("doctorId"))) result.put(row);
        }
        for (JSONObject row : availability) {
            if (date.equals(row.optString("date")) && (doctorId == 0 || doctorId == row.optInt("doctorId"))) free.put(row);
        }
        return ClinicProtocol.ok().put("data", new JSONObject().put("assignments", result).put("availability", free));
    }

    static JSONObject setAvailability(int doctorId, JSONObject data, LocalDate today) {
        String date = data.optString("date");
        String shift = data.optString("shift");
        boolean available = data.optBoolean("available");
        String reason = data.optString("reason").trim();
        if (doctorId <= 0 || !validDate(date, today) || !SHIFTS.contains(shift)
                || !(data.opt("available") instanceof Boolean) || (!available && (reason.isEmpty() || reason.length() > 500))) {
            return ClinicProtocol.error("VALIDATION_ERROR", "Kiểm tra ngày, ca và lý do báo bận.");
        }
        JSONObject entry = findAvailability(doctorId, date, shift);
        if (entry == null) {
            entry = new JSONObject().put("doctorId", doctorId).put("date", date).put("shift", shift);
            availability.add(entry);
        }
        entry.put("available", available).put("reason", reason);
        return ClinicProtocol.ok().put("data", entry);
    }

    static JSONObject assign(JSONObject data, LocalDate today) {
        int doctorId = data.optInt("doctorId");
        String date = data.optString("date");
        String shift = data.optString("shift");
        String room = data.optString("room").trim().toUpperCase(java.util.Locale.ROOT);
        String type = data.optString("type");
        int capacity = data.optInt("capacity");
        if (!validDate(date, today) || !SHIFTS.contains(shift) || ClinicStore.roomCapacity(room) < capacity
                || !Set.of("CLINIC", "ON_CALL").contains(type) || capacity < 1 || capacity > 20) {
            return ClinicProtocol.error("VALIDATION_ERROR", "Ngày, ca, phòng, loại ca hoặc sức chứa không hợp lệ.");
        }
        if (!isAvailable(doctorId, date, shift)) {
            return ClinicProtocol.error("BUSINESS_RULE", "Bác sĩ chưa báo rảnh trong ca này.");
        }
        for (JSONObject assignment : assignments) {
            if (date.equals(assignment.optString("date")) && shift.equals(assignment.optString("shift"))
                    && (doctorId == assignment.optInt("doctorId") || room.equals(assignment.optString("room")))) {
                return ClinicProtocol.error("CONFLICT", "Bác sĩ hoặc phòng đã có ca trùng thời gian.");
            }
        }
        JSONObject assignment = new JSONObject().put("id", nextAssignmentId()).put("doctorId", doctorId)
                .put("date", date).put("shift", shift).put("room", room).put("type", type).put("capacity", capacity);
        assignments.add(assignment);
        return ClinicProtocol.ok().put("data", assignment).put("objectId", assignment.optInt("id"));
    }

    static JSONObject bookableAssignment(int doctorId, String date, String slot) {
        String shift = slot.substring(0, 2).compareTo("14") < 0 ? "AM" : "PM";
        if (!isAvailable(doctorId, date, shift)) return null;
        for (JSONObject assignment : assignments) {
            if (date.equals(assignment.optString("date")) && shift.equals(assignment.optString("shift"))
                    && doctorId == assignment.optInt("doctorId") && "CLINIC".equals(assignment.optString("type"))) {
                return assignment;
            }
        }
        return null;
    }

    static boolean isAvailable(int doctorId, String date, String shift) {
        JSONObject availability = findAvailability(doctorId, date, shift);
        return availability != null && availability.optBoolean("available");
    }

    private static JSONObject findAvailability(int doctorId, String date, String shift) {
        for (JSONObject row : availability) {
            if (date.equals(row.optString("date")) && shift.equals(row.optString("shift")) && doctorId == row.optInt("doctorId")) {
                return row;
            }
        }
        return null;
    }

    static List<String> slots() {
        List<String> slots = new ArrayList<>();
        for (LocalTime start = LocalTime.of(7, 0); start.isBefore(LocalTime.of(21, 0)); start = start.plusMinutes(30)) {
            slots.add(start + " - " + start.plusMinutes(30));
        }
        return List.copyOf(slots);
    }

    private static int nextAssignmentId() {
        return assignments.stream().mapToInt(row -> row.optInt("id")).max().orElse(0) + 1;
    }

    private static boolean validDate(String date, LocalDate today) {
        try {
            LocalDate selected = LocalDate.parse(date);
            return !selected.isBefore(today) && !selected.isAfter(today.plusDays(365));
        } catch (java.time.DateTimeException e) {
            return false;
        }
    }
}
