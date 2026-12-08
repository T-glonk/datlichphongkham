package com.phongkham.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class ClinicStaffing {
    static final List<JSONObject> availability = new ArrayList<>();
    static final List<JSONObject> assignments = new ArrayList<>();

    private ClinicStaffing() {}

    static void seed() {
        for (JSONObject shift : ClinicSchedule.assignments) {
            if (shift.optInt("doctorId") != 1) continue;
            String date = shift.optString("date");
            String period = shift.optString("shift");
            int receptionist = "AM".equals(period) ? 7 : 8;
            availability.add(free(11, date, period, true, ""));
            availability.add(free(receptionist, date, period, true, ""));
            assignments.add(assignment(shift, 11, "NURSE"));
            assignments.add(assignment(shift, receptionist, "STAFF"));
        }
    }

    static JSONObject reportAvailability(JSONObject data, JSONObject actor) {
        JSONObject employee = byAccount(actor.optInt("id"));
        String period = data.optString("shift");
        String date = data.optString("date");
        String reason = data.optString("reason").trim();
        boolean available = data.optBoolean("available");
        if (employee == null || !validDay(date) || !Set.of("AM", "PM").contains(period)
                || !(data.opt("available") instanceof Boolean)
                || (!available && (reason.isBlank() || reason.length() > 500))) {
            return ClinicProtocol.error("VALIDATION_ERROR", "Kiểm tra ngày, ca và lý do báo bận.");
        }
        int employeeId = employee.optInt("id");
        JSONObject row = availability.stream().filter(item -> item.optInt("employeeId") == employeeId
                && date.equals(item.optString("date")) && period.equals(item.optString("shift"))).findFirst().orElse(null);
        if (row == null) {
            availability.add(free(employeeId, date, period, available, reason));
        } else {
            row.put("available", available).put("reason", reason);
        }
        return ClinicProtocol.ok().put("objectId", employeeId).put("after", new JSONObject().put("available", available));
    }

    static JSONObject list(String date, JSONObject actor) {
        JSONArray rows = new JSONArray();
        JSONObject employee = byAccount(actor.optInt("id"));
        boolean own = "NURSE".equals(actor.optString("role"));
        for (JSONObject record : assignments) {
            if (!date.equals(record.optString("date")) || (own && (employee == null
                    || record.optInt("employeeId") != employee.optInt("id")))) continue;
            JSONObject picked = find(ClinicOperations.employees, record.optInt("employeeId"));
            rows.put(new JSONObject(record.toString()).put("name", picked.optString("fullName")));
        }
        return ClinicProtocol.ok().put("data", rows);
    }

    static JSONObject candidates(int assignmentId, String role) {
        JSONObject shift = find(ClinicSchedule.assignments, assignmentId);
        if (shift == null || !Set.of("NURSE", "STAFF").contains(role)) {
            return ClinicProtocol.error("VALIDATION_ERROR", "Ca hoặc vai trò hỗ trợ không hợp lệ.");
        }
        JSONArray result = new JSONArray();
        for (JSONObject employee : ClinicOperations.employees) {
            if (eligible(employee, shift, role)) {
                result.put(new JSONObject().put("id", employee.optInt("id")).put("name", employee.optString("fullName")));
            }
        }
        return ClinicProtocol.ok().put("data", result);
    }

    static JSONObject assign(JSONObject data) {
        JSONObject shift = find(ClinicSchedule.assignments, data.optInt("assignmentId"));
        JSONObject employee = find(ClinicOperations.employees, data.optInt("employeeId"));
        String role = data.optString("role");
        if (shift == null || employee == null || !Set.of("NURSE", "STAFF").contains(role)) {
            return ClinicProtocol.error("VALIDATION_ERROR", "Chọn ca và nhân sự hợp lệ.");
        }
        if (shift.optBoolean("locked") || !validDay(shift.optString("date")) || !eligible(employee, shift, role)) {
            return ClinicProtocol.error("CONFLICT", "Ca đã khóa, nhân sự không rảnh hoặc đã có ca trùng.");
        }
        for (JSONObject existing : assignments) {
            if (existing.optInt("assignmentId") == shift.optInt("id") && role.equals(existing.optString("role"))) {
                return ClinicProtocol.error("CONFLICT", "Vị trí đã có người. Hãy dùng nghiệp vụ thay thế.");
            }
        }
        JSONObject row = assignment(shift, employee.optInt("id"), role);
        assignments.add(row);
        return ClinicProtocol.ok().put("objectId", row.optInt("id"));
    }

    static JSONObject replace(JSONObject data, JSONObject actor) {
        JSONObject current = find(assignments, data.optInt("supportId"));
        JSONObject employee = find(ClinicOperations.employees, data.optInt("employeeId"));
        String reason = data.optString("reason").trim();
        if (current == null || employee == null || reason.isBlank() || reason.length() > 500) {
            return ClinicProtocol.error("VALIDATION_ERROR", "Chọn người thay và nhập lý do.");
        }
        JSONObject shift = find(ClinicSchedule.assignments, current.optInt("assignmentId"));
        int previous = current.optInt("employeeId");
        String date = shift.optString("date");
        String period = shift.optString("shift");
        if (!validDay(date) || shift.optBoolean("locked") || isAvailable(previous, date, period)
                || !eligible(employee, shift, current.optString("role"))) {
            return ClinicProtocol.error("CONFLICT", "Cần người đã báo bận và nhân sự thay cùng vai trò đang rảnh.");
        }
        current.put("employeeId", employee.optInt("id"));
        ServerDatabase.notifyAccount(employee.optInt("accountId"), "Bạn có ca thay thế", date + " · " + period);
        return ClinicProtocol.ok().put("objectId", current.optInt("id"))
                .put("before", new JSONObject().put("employeeId", previous))
                .put("after", new JSONObject().put("employeeId", employee.optInt("id"))
                        .put("assignmentId", shift.optInt("id")).put("reason", reason));
    }

    static boolean assignedNurse(int agendaId, int accountId) {
        JSONObject employee = byAccount(accountId);
        if (employee == null) return false;
        return assignments.stream().anyMatch(row -> row.optInt("assignmentId") == agendaId
                && row.optInt("employeeId") == employee.optInt("id") && "NURSE".equals(row.optString("role")));
    }

    static boolean assignedReceptionist(String date, String period, int accountId) {
        JSONObject employee = byAccount(accountId);
        if (employee == null) return false;
        return assignments.stream().anyMatch(row -> date.equals(row.optString("date"))
                && period.equals(row.optString("shift")) && row.optInt("employeeId") == employee.optInt("id")
                && "STAFF".equals(row.optString("role")));
    }

    static JSONObject byAccount(int accountId) {
        return ClinicOperations.employees.stream().filter(item -> item.optInt("accountId") == accountId)
                .findFirst().orElse(null);
    }

    static boolean isAvailable(int employeeId, String date, String period) {
        return availability.stream().anyMatch(row -> row.optInt("employeeId") == employeeId
                && date.equals(row.optString("date")) && period.equals(row.optString("shift")) && row.optBoolean("available"));
    }

    private static boolean eligible(JSONObject employee, JSONObject shift, String role) {
        int id = employee.optInt("id");
        if (!role.equals(employee.optString("employeeType")) || !"ACTIVE".equals(employee.optString("status"))
                || ServerDatabase.activeAccount(employee.optInt("accountId")) == null) return false;
        String date = shift.optString("date");
        String period = shift.optString("shift");
        if (!isAvailable(id, date, period)) return false;
        return assignments.stream().noneMatch(row -> row.optInt("employeeId") == id
                && date.equals(row.optString("date")) && period.equals(row.optString("shift")));
    }

    private static boolean validDay(String value) {
        try {
            LocalDate date = LocalDate.parse(value);
            return !date.isBefore(ServerDatabase.today()) && !date.isAfter(ServerDatabase.today().plusDays(365));
        } catch (java.time.DateTimeException e) {
            return false;
        }
    }

    private static JSONObject free(int employeeId, String date, String shift, boolean available, String reason) {
        return new JSONObject().put("employeeId", employeeId).put("date", date).put("shift", shift)
                .put("available", available).put("reason", reason);
    }

    private static JSONObject assignment(JSONObject shift, int employeeId, String role) {
        return new JSONObject().put("id", assignments.size() + 1).put("assignmentId", shift.optInt("id"))
                .put("employeeId", employeeId).put("date", shift.optString("date")).put("shift", shift.optString("shift")).put("role", role);
    }

    private static JSONObject find(List<JSONObject> rows, int id) {
        return rows.stream().filter(row -> row.optInt("id") == id).findFirst().orElse(null);
    }
}
