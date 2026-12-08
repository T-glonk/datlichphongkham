package com.phongkham.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class ClinicOperations {
    static final List<JSONObject> employees = new ArrayList<>();
    static final List<JSONObject> assets = new ArrayList<>();
    static final List<JSONObject> proposals = new ArrayList<>();
    static final List<JSONObject> payroll = new ArrayList<>();
    static final List<JSONObject> payrollItems = new ArrayList<>();
    static final List<JSONObject> supportPayrollItems = new ArrayList<>();

    private ClinicOperations() {}

    static void seed(List<JSONObject> accounts) {
        for (JSONObject account : accounts) {
            if ("PATIENT".equals(account.optString("role"))) continue;
            int id = account.optInt("id");
            employees.add(new JSONObject().put("id", id).put("accountId", id)
                    .put("fullName", account.optString("fullName")).put("phone", account.optString("phone"))
                    .put("employeeType", account.optString("role")).put("status", "ACTIVE"));
        }
    }

    static JSONObject list(List<JSONObject> records) {
        return ClinicProtocol.ok().put("data", new JSONArray(records));
    }

    static JSONObject employeeList(boolean ratesVisible) {
        List<JSONObject> result = new ArrayList<>();
        for (JSONObject employee : employees) {
            JSONObject view = new JSONObject(employee.toString());
            if (!ratesVisible) view.remove("shiftRate");
            result.add(view);
        }
        return list(result);
    }

    static JSONObject saveEmployee(JSONObject data) {
        int id = data.optInt("id");
        JSONObject employee = find(employees, id);
        if (id != 0 && employee == null) return notFound();
        if (employee != null && Set.of("OWNER", "ADMIN", "HR_MANAGER", "OPS_MANAGER").contains(employee.optString("employeeType"))) {
            return ClinicProtocol.error("FORBIDDEN", "Hồ sơ nằm ngoài phạm vi cập nhật nhân sự.");
        }
        String name = data.optString("fullName").trim();
        String phone = ServerDatabase.normalizePhone(data.optString("phone"));
        String type = data.optString("employeeType");
        String status = data.optString("status", "ACTIVE");
        if (name.isEmpty() || name.length() > 150 || !phone.matches("0[35789][0-9]{8}")
                || !Set.of("ADMIN", "DOCTOR", "NURSE", "STAFF", "ACCOUNTANT", "FACILITY", "HR_MANAGER", "OPS_MANAGER").contains(type)
                || !Set.of("ACTIVE", "INACTIVE").contains(status)) return invalid("Kiểm tra họ tên, SĐT, loại và trạng thái nhân sự.");
        if (employee != null && employee.optInt("accountId") > 0
                && (!employee.optString("employeeType").equals(type) || "INACTIVE".equals(status))) {
            return ClinicProtocol.error("BUSINESS_RULE", "Chủ hoặc Admin phải xử lý riêng trạng thái của tài khoản liên kết.");
        }
        for (JSONObject other : employees) {
            if (other != employee && phone.equals(other.optString("phone"))) {
                return ClinicProtocol.error("CONFLICT", "Số điện thoại đã có hồ sơ nhân sự.");
            }
        }
        if (employee == null) {
            employee = new JSONObject().put("id", nextId(employees));
            employees.add(employee);
        }
        JSONObject before = new JSONObject().put("status", employee.optString("status"));
        employee.put("fullName", name).put("phone", phone).put("employeeType", type).put("status", status);
        return changed(employee, before, new JSONObject().put("status", status));
    }

    static JSONObject setRate(int id, long rate) {
        JSONObject row = find(employees, id);
        if (row == null) return notFound();
        if (rate < 1 || rate > 100_000_000L) return invalid("Đơn giá ca phải là số VND hợp lệ.");
        JSONObject before = new JSONObject().put("shiftRate", row.optLong("shiftRate"));
        row.put("shiftRate", rate);
        return changed(row, before, new JSONObject().put("shiftRate", rate));
    }

    static JSONObject addAsset(JSONObject data) {
        String name = data.optString("name").trim();
        String room = data.optString("room").trim();
        int quantity = data.optInt("quantity", -1);
        if (name.isEmpty() || name.length() > 150 || ClinicStore.roomCapacity(room) == 0 || quantity < 0 || quantity > 100_000) {
            return invalid("Nhập tên, phòng đang hoạt động và số lượng hợp lệ.");
        }
        JSONObject asset = new JSONObject().put("id", nextId(assets)).put("name", name)
                .put("room", room).put("quantity", quantity).put("status", "AVAILABLE");
        assets.add(asset);
        return changed(asset, null, new JSONObject().put("status", "AVAILABLE"));
    }

    static JSONObject changeAsset(JSONObject data) {
        int id = data.optInt("id");
        String status = data.optString("status");
        String note = data.optString("note");
        JSONObject asset = find(assets, id);
        if (asset == null) return notFound();
        if (!Set.of("AVAILABLE", "BROKEN", "LOW_STOCK", "OUT_OF_STOCK", "MAINTENANCE").contains(status)
                || note.isBlank() || note.length() > 1000) return invalid("Chọn trạng thái và ghi chú hợp lệ.");
        String previousDue = asset.optString("maintenanceDueDate");
        String maintenanceDue = data.optString("maintenanceDueDate", previousDue).trim();
        if (!maintenanceDue.isEmpty()) {
            try {
                maintenanceDue = LocalDate.parse(maintenanceDue).toString();
            } catch (java.time.DateTimeException e) {
                return invalid("Ngày kiểm tra bảo trì phải theo dạng YYYY-MM-DD.");
            }
        }
        String previous = asset.optString("status");
        JSONObject before = new JSONObject().put("status", previous).put("maintenanceDueDate", previousDue);
        asset.put("status", status).put("note", note.trim()).put("updatedAt", Instant.now().toString());
        if (!previousDue.equals(maintenanceDue)) {
            asset.put("maintenanceDueDate", maintenanceDue);
            asset.remove("maintenanceReminderFor");
        }
        long affected = "AVAILABLE".equals(status) ? 0 : ServerDatabase.bookingsAffectedByAsset(asset.optString("room"));
        if (!status.equals(previous) && !"AVAILABLE".equals(status)) {
            ServerDatabase.notifyOperationsOfAsset(asset, affected);
        }
        return changed(asset, before, new JSONObject().put("status", status).put("affectedBookings", affected)
                .put("maintenanceDueDate", maintenanceDue));
    }

    static boolean remindAssetMaintenance(LocalDate day) {
        boolean changed = false;
        String date = day.toString();
        for (JSONObject asset : assets) {
            String due = asset.optString("maintenanceDueDate");
            if (due.isEmpty() || due.compareTo(date) > 0 || due.equals(asset.optString("maintenanceReminderFor"))) continue;
            ServerDatabase.notifyAssetMaintenance(asset, due);
            asset.put("maintenanceReminderFor", due);
            changed = true;
        }
        return changed;
    }

    static JSONObject listAssets() {
        JSONArray rows = new JSONArray();
        for (JSONObject asset : assets) {
            JSONObject view = new JSONObject(asset.toString());
            if (!"AVAILABLE".equals(asset.optString("status"))) {
                view.put("affectedBookings", ServerDatabase.bookingsAffectedByAsset(asset.optString("room")));
            }
            rows.put(view);
        }
        return ClinicProtocol.ok().put("data", rows);
    }

    static JSONObject proposalList(JSONObject actor) {
        boolean all = Set.of("OWNER", "OPS_MANAGER", "ACCOUNTANT").contains(actor.optString("role"));
        List<JSONObject> result = new ArrayList<>();
        for (JSONObject proposal : proposals) {
            if (all || proposal.optInt("author") == actor.optInt("id")) result.add(proposal);
        }
        return list(result);
    }

    static JSONObject propose(JSONObject data, JSONObject actor) {
        JSONObject asset = find(assets, data.optInt("assetId"));
        if (asset == null) return notFound();
        int quantity = data.optInt("quantity");
        String reason = data.optString("reason").trim();
        String urgency = data.optString("urgency");
        if (quantity < 1 || quantity > 100_000 || reason.isEmpty() || reason.length() > 1000
                || !Set.of("NORMAL", "URGENT").contains(urgency)) return invalid("Kiểm tra số lượng, mức khẩn và lý do.");
        JSONObject proposal = new JSONObject().put("id", nextId(proposals)).put("assetId", asset.optInt("id"))
                .put("name", asset.optString("name")).put("quantity", quantity).put("reason", reason).put("urgency", urgency)
                .put("author", actor.optInt("id")).put("status", "PENDING").put("createdAt", Instant.now().toString());
        proposals.add(proposal);
        return changed(proposal, null, new JSONObject().put("status", "PENDING"));
    }

    static JSONObject reviewProposal(JSONObject data, JSONObject actor) {
        JSONObject proposal = find(proposals, data.optInt("id"));
        if (proposal == null) return notFound();
        if (!"PENDING".equals(proposal.optString("status")) || proposal.optInt("author") == actor.optInt("id")) {
            return ClinicProtocol.error("BUSINESS_RULE", "Đề xuất đã được xử lý hoặc do chính người duyệt tạo.");
        }
        String decision = data.optString("decision");
        String note = data.optString("note").trim();
        if (!Set.of("APPROVED", "REJECTED").contains(decision) || note.isEmpty() || note.length() > 1000) {
            return invalid("Cần chọn kết quả và ghi lý do duyệt hoặc từ chối.");
        }
        long limit = "APPROVED".equals(decision) ? data.optLong("approvedLimit", -1) : 0;
        if (limit < 0 || limit > 100_000_000L) return invalid("Nhập hạn mức chi được duyệt.");
        proposal.put("approvedLimit", limit);
        proposal.put("status", decision).put("reviewNote", note).put("reviewer", actor.optInt("id"))
                .put("reviewedAt", Instant.now().toString());
        ServerDatabase.notifyAccount(proposal.optInt("author"), "Đề xuất đã được xử lý", "Đề xuất #" + proposal.optInt("id"));
        return changed(proposal, new JSONObject().put("status", "PENDING"), new JSONObject().put("status", decision).put("approvedLimit", limit));
    }

    static JSONObject changeAssetQuantity(JSONObject data) {
        JSONObject asset = find(assets, data.optInt("id"));
        if (asset == null) return notFound();
        int delta = data.optInt("delta");
        String note = data.optString("note").trim();
        String document = data.optString("document").trim();
        long quantity = (long) asset.optInt("quantity") + delta;
        if (delta == 0 || quantity < 0 || quantity > 100_000 || note.isBlank() || note.length() > 1000
                || document.isBlank() || document.length() > 150) return invalid("Nhập số lượng, chứng từ và lý do hợp lệ.");
        JSONObject before = new JSONObject().put("quantity", asset.optInt("quantity"));
        asset.put("quantity", quantity).put("stockAt", Instant.now().toString());
        return changed(asset, before, new JSONObject().put("quantity", quantity).put("delta", delta)
                .put("document", document).put("note", note));
    }

    static JSONObject recordProposalExpense(JSONObject data, JSONObject actor) {
        JSONObject proposal = find(proposals, data.optInt("id"));
        if (proposal == null) return notFound();
        if (!"APPROVED".equals(proposal.optString("status")) || proposal.has("expenseAt")
                || proposal.optInt("author") == actor.optInt("id")) {
            return ClinicProtocol.error("BUSINESS_RULE", "Chỉ đối soát một lần đề xuất đã được duyệt.");
        }
        long amount = data.optLong("amount", -1);
        String document = data.optString("document").trim();
        if (amount < 0 || amount > proposal.optLong("approvedLimit") || document.isBlank() || document.length() > 150) {
            return invalid("Số tiền vượt mức đã duyệt hoặc thiếu mã chứng từ.");
        }
        if (proposals.stream().anyMatch(row -> document.equalsIgnoreCase(row.optString("expenseDocument")))) {
            return ClinicProtocol.error("CONFLICT", "Chứng từ đã được đối soát.");
        }
        proposal.put("expenseAmount", amount).put("expenseDocument", document)
                .put("expenseBy", actor.optInt("id")).put("expenseAt", Instant.now().toString());
        return changed(proposal, null, new JSONObject().put("amount", amount).put("document", document));
    }

    static JSONObject lockShift(int id) {
        JSONObject shift = find(ClinicSchedule.assignments, id);
        if (shift == null) return notFound();
        if (!LocalDate.parse(shift.optString("date")).isBefore(ServerDatabase.today()) || shift.optBoolean("locked")) {
            return ClinicProtocol.error("BUSINESS_RULE", "Chỉ khóa ca đã kết thúc và chưa khóa.");
        }
        if (!ClinicSchedule.isAvailable(shift.optInt("doctorId"), shift.optString("date"), shift.optString("shift"))) {
            return ClinicProtocol.error("BUSINESS_RULE", "Cần đối soát ca của bác sĩ báo bận trước khi khóa.");
        }
        shift.put("locked", true);
        return changed(shift, new JSONObject().put("locked", false), new JSONObject().put("locked", true));
    }

    static JSONObject preparePayroll(JSONObject data, JSONObject actor) {
        JSONObject employee = find(employees, data.optInt("employeeId"));
        if (employee == null) return notFound();
        int doctorId = ServerDatabase.doctorForUser(employee.optInt("accountId"));
        long rate = employee.optLong("shiftRate");
        String from = data.optString("from");
        String to = data.optString("to");
        try {
            if (LocalDate.parse(from).isAfter(LocalDate.parse(to)) || !LocalDate.parse(to).isBefore(ServerDatabase.today())) {
                return invalid("Kỳ lương phải kết thúc trước hôm nay.");
            }
        } catch (java.time.DateTimeException e) {
            return invalid("Ngày kỳ lương cần theo dạng năm-tháng-ngày.");
        }
        if (rate <= 0) return invalid("Cần đơn giá ca được phê duyệt.");
        boolean doctor = doctorId > 0;
        String assignmentKey = doctor ? "assignmentId" : "supportId";
        String ownerKey = doctor ? "doctorId" : "employeeId";
        int ownerId = doctor ? doctorId : employee.optInt("id");
        List<JSONObject> source = doctor ? ClinicSchedule.assignments : ClinicStaffing.assignments;
        List<JSONObject> lines = doctor ? payrollItems : supportPayrollItems;
        List<JSONObject> shifts = new ArrayList<>();
        for (JSONObject item : source) {
            String date = item.optString("date");
            if (item.optInt(ownerKey) != ownerId || date.compareTo(from) < 0 || date.compareTo(to) > 0) continue;
            JSONObject parent = doctor ? item : find(ClinicSchedule.assignments, item.optInt("assignmentId"));
            if (!parent.optBoolean("locked")) return ClinicProtocol.error("BUSINESS_RULE", "Kỳ còn ca chưa khóa.");
            boolean used = lines.stream().anyMatch(line -> line.optInt(assignmentKey) == item.optInt("id"));
            if (!used && (doctor || ClinicStaffing.isAvailable(ownerId, date, item.optString("shift")))) shifts.add(item);
        }
        if (shifts.isEmpty()) return invalid("Kỳ lương chưa có ca hợp lệ hoặc các ca đã được tính.");
        long base = Math.multiplyExact(rate, shifts.size());
        long adjustment;
        try {
            adjustment = data.optBigDecimal("adjustment", java.math.BigDecimal.ZERO).longValueExact();
        } catch (ArithmeticException e) {
            return invalid("Số tiền điều chỉnh không hợp lệ.");
        }
        String explanation = data.optString("adjustmentReason").trim();
        String evidence = data.optString("evidence").trim();
        if (adjustment < -base || adjustment > base || (adjustment != 0 && (explanation.isBlank() || evidence.isBlank()))
                || explanation.length() > 1000 || evidence.length() > 150) {
            return invalid("Điều chỉnh cần số tiền, lý do và mã chứng từ hợp lệ.");
        }
        int id = nextId(payroll);
        JSONObject entry = new JSONObject().put("id", id).put("employeeId", employee.optInt("id"))
                .put("name", employee.optString("fullName")).put("from", from).put("to", to)
                .put("shiftCount", shifts.size()).put("base", base).put("adjustment", adjustment)
                .put("adjustmentReason", explanation).put("evidence", evidence).put("total", Math.addExact(base, adjustment))
                .put("status", "DRAFT").put("author", actor.optInt("id"));
        for (JSONObject shift : shifts) {
            lines.add(new JSONObject().put(assignmentKey, shift.optInt("id")).put("payrollId", id).put("amount", rate));
        }
        payroll.add(entry);
        return changed(entry, null, new JSONObject().put("status", "DRAFT"));
    }

    static JSONObject changePayroll(int id, JSONObject actor, String next, String note) {
        JSONObject entry = find(payroll, id);
        if (entry == null) return notFound();
        String before = entry.optString("status");
        String previous = switch (next) {
            case "REVIEWED" -> "DRAFT";
            case "APPROVED" -> "REVIEWED";
            case "PAID" -> "APPROVED";
            default -> "";
        };
        int actorId = actor.optInt("id");
        if (!previous.equals(before) || (!"PAID".equals(next) && entry.optInt("author") == actorId)
                || ("APPROVED".equals(next) && entry.optInt("reviewer") == actorId)) {
           return ClinicProtocol.error("BUSINESS_RULE", "Chưa đúng thứ tự hoặc người thực hiện không độc lập.");
        }
        if (note.isBlank() || note.length() > 1000) return invalid("Nhập nội dung xác nhận.");
        entry.put("status", next).put("lastNote", note.trim()).put("updatedAt", Instant.now().toString());
        if ("REVIEWED".equals(next)) entry.put("reviewer", actorId);
        if ("APPROVED".equals(next)) entry.put("approver", actorId);
        if ("PAID".equals(next)) entry.put("paidBy", actorId);
        return changed(entry, new JSONObject().put("status", before), new JSONObject().put("status", next));
    }

    private static JSONObject find(List<JSONObject> list, int id) {
        for (JSONObject item : list) if (item.optInt("id") == id) return item;
        return null;
    }

    private static int nextId(List<JSONObject> list) {
        return list.stream().mapToInt(row -> row.optInt("id")).max().orElse(0) + 1;
    }

    private static JSONObject invalid(String message) {
        return ClinicProtocol.error("VALIDATION_ERROR", message);
    }

    private static JSONObject notFound() {
        return ClinicProtocol.error("NOT_FOUND", "Không tìm thấy dữ liệu.");
    }

    private static JSONObject changed(JSONObject row, JSONObject before, JSONObject after) {
        JSONObject response = ClinicProtocol.ok().put("objectId", row.optInt("id")).put("data", row);
        if (before != null) response.put("before", before);
        return response.put("after", after);
    }
}
