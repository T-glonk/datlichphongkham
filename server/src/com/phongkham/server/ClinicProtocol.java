package com.phongkham.server;

import org.json.JSONObject;

import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ClinicProtocol {
    private static final long SESSION_SECONDS = 30 * 60;
    private static final Map<String, Session> SESSIONS = new HashMap<>();
    private static final Map<String, FailureWindow> LOGIN_FAILURES = new HashMap<>();
    private static final Map<String, String> PUBLIC_ACTIONS = Map.of(
            "LOGIN", "AUTH_LOGIN", "REGISTER", "AUTH_REGISTER");
    private static final Set<String> APPOINTMENT_AUDIT_ACTIONS = Set.of(
            "APPOINTMENT_CREATE", "APPOINTMENT_RESCHEDULE", "APPOINTMENT_CANCEL", "APPOINTMENT_CHECK_IN",
            "APPOINTMENT_UPDATE_STATUS", "CLINICAL_SAVE_VITALS", "MEDICAL_RECORD_FINALIZE");
    private static final Map<String, String> ALIASES = Map.of(
            "BOOK_APPOINTMENT", "APPOINTMENT_CREATE",
            "CHECK_IN_PATIENT", "APPOINTMENT_CHECK_IN",
            "UPDATE_APPOINTMENT_STATUS", "APPOINTMENT_UPDATE_STATUS",
            "GET_PATIENT_APPOINTMENTS", "APPOINTMENT_LIST_OWN",
            "SAVE_MEDICAL_RECORD", "MEDICAL_RECORD_FINALIZE",
            "CREATE_INVOICE", "INVOICE_CREATE");

    private ClinicProtocol() {}

    static synchronized JSONObject handle(JSONObject request, String clientAddress) {
        String requestId = request.optString("requestId");
        JSONObject response;
        try {
            if (request.optInt("version") != 1 || !validId(requestId)
                    || request.optJSONObject("data") == null) {
                return envelope(requestId, error("VALIDATION_ERROR", "Yêu cầu TCP không hợp lệ."));
            }
            Instant.parse(request.optString("timestamp"));
            String action = request.optString("action");
            action = PUBLIC_ACTIONS.getOrDefault(action, ALIASES.getOrDefault(action, action));
            JSONObject data = request.optJSONObject("data");
            long start = System.nanoTime();
            response = dispatch(action, data, requestId, request.optString("token"), clientAddress);
            String metric = ClinicPermissions.known(action) || action.equals("AUTH_LOGIN") ? action : "OTHER";
            ClinicMetrics.record(metric, success(response), (System.nanoTime() - start) / 1000);
        } catch (java.time.format.DateTimeParseException e) {
            response = error("VALIDATION_ERROR", "Thời điểm gửi không hợp lệ.");
        } catch (RuntimeException e) {
            System.err.println("Lỗi xử lý yêu cầu " + (validId(requestId) ? requestId : "[không hợp lệ]"));
            response = error("INTERNAL_ERROR", "Máy chủ không xử lý được yêu cầu.");
        }
        return envelope(requestId, response);
    }

    static synchronized void maintenance() {
        boolean followUps = ServerDatabase.remindFollowUps();
        boolean maintenance = ClinicOperations.remindAssetMaintenance(ServerDatabase.today());
        if (followUps || maintenance) ServerDatabase.save(0, null, null);
    }

    private static JSONObject dispatch(String action, JSONObject data, String requestId,
                                       String token, String clientAddress) {
        long now = Instant.now().getEpochSecond();
        if ("AUTH_LOGIN".equals(action)) {
            LOGIN_FAILURES.values().removeIf(window -> window.expiresAt <= now);
            FailureWindow failures = LOGIN_FAILURES.get(clientAddress);
            if (failures != null && failures.attempts >= 8) {
                return error("RATE_LIMIT", "Bạn thử đăng nhập quá nhiều lần. Vui lòng thử lại sau.");
            }
            JSONObject response = ServerDatabase.login(data.optString("account"), data.optString("password"));
            if (!success(response)) {
                if (LOGIN_FAILURES.size() < 4096) {
                    LOGIN_FAILURES.computeIfAbsent(clientAddress, key -> new FailureWindow(now + 60)).attempts++;
                }
                return response;
            }
            LOGIN_FAILURES.remove(clientAddress);
            JSONObject loginActor = response.optJSONObject("user");
            ServerDatabase.logAudit(loginActor.optInt("id"), loginActor.optString("fullName"), loginActor.optString("role"),
                    "AUTH_LOGIN", "Đăng nhập thành công", requestId, loginActor.optInt("id"), null, null, clientAddress);
            ServerDatabase.save(0, null, null);
            return issueSession(response, now);
        }
        if (java.util.Set.of("AUTH_REGISTER_REQUEST", "AUTH_REGISTER", "AUTH_RESET_REQUEST", "AUTH_RESET_PASSWORD").contains(action)) {
            return otpAction(action, data, now);
        }

        Session session = SESSIONS.get(token);
        JSONObject actor = session == null || session.expiresAt <= now
                ? null : ServerDatabase.activeAccount(session.accountId);
        if (actor == null) {
            SESSIONS.remove(token);
            return error("UNAUTHENTICATED", "Phiên đã hết hạn. Vui lòng đăng nhập lại.");
        }
        if (!session.allow(now)) return error("RATE_LIMIT", "Quá nhiều yêu cầu. Vui lòng thử lại sau.");
        int accountId = actor.optInt("id");
        String role = actor.optString("role");
        if (actor.optBoolean("mustChangePassword") && !Set.of("AUTH_CHANGE_PASSWORD", "AUTH_LOGOUT").contains(action)) {
            return error("BUSINESS_RULE", "Cần đổi mật khẩu ban đầu trước khi sử dụng tài khoản.");
        }
        if (ClinicPermissions.known(action) && !ClinicStore.hasPermission(role, action)) {
            if ("ACCOUNT_SET_ROLE".equals(action)) {
                auditDeniedRoleChange(actor, data.optInt("accountId"), requestId, clientAddress);
            }
            return forbidden();
        }
        switch (action) {
            case "AUTH_LOGOUT":
                SESSIONS.remove(token);
                return ok();
            case "AUTH_CHANGE_PASSWORD":
                String newPassword = data.optString("password");
                if (!validNewPassword(newPassword)
                        || !success(ServerDatabase.login(actor.optString("phone"), data.optString("currentPassword")))) {
                    return error("VALIDATION_ERROR", "Mật khẩu hiện tại hoặc mật khẩu mới không hợp lệ.");
                }
                return changePassword(actor, newPassword, action);
            case "GET_SPECIALTIES":
                return ServerDatabase.getSpecialties();
            case "SHIFT_SUPPORT_LIST":
                return ClinicStaffing.list(data.optString("date"), actor);
            case "SHIFT_SUPPORT_CANDIDATES":
                return ClinicStaffing.candidates(data.optInt("assignmentId"), data.optString("role"));
            case "SCHEDULE_LIST":
                if ("DOCTOR".equals(role)) return ClinicSchedule.list(data.optString("date"), ServerDatabase.doctorForUser(accountId));
                if (isReceptionist(role) || java.util.Set.of("OWNER", "HR_MANAGER", "OPS_MANAGER").contains(role)) {
                    return ClinicSchedule.list(data.optString("date"), data.optInt("doctorId"));
                }
                return forbidden();
            case "SHIFT_REPLACEMENT_CANDIDATES":
                return ServerDatabase.replacementCandidates(data.optInt("assignmentId"));
            case "GET_CONSULTATION_SERVICES":
                if (!ServerDatabase.hasSpecialty(data.optInt("specialtyId"))) return error("VALIDATION_ERROR", "Chọn chuyên khoa hợp lệ.");
                return ok().put("data", ClinicStore.services(data.optInt("specialtyId"), "CONSULTATION"));
            case "GET_DOCTORS":
                return ServerDatabase.getDoctors(data.optString("keyword"), data.optInt("specialtyId"));
            case "GET_AVAILABLE_SLOTS":
                return ServerDatabase.getAvailableSlots(data.optInt("doctorId"), data.optString("date"));
            case "APPOINTMENT_LIST_OWN":
                return "PATIENT".equals(role) ? ServerDatabase.getPatientAppointments(ServerDatabase.patientForUser(accountId)) : forbidden();
            case "GET_DOCTOR_APPOINTMENTS":
                return "DOCTOR".equals(role)
                        ? ServerDatabase.getDoctorAppointments(ServerDatabase.doctorForUser(accountId), data.optString("date"))
                        : forbidden();
            case "PATIENT_PROFILE_GET":
                return "PATIENT".equals(role) ? ServerDatabase.getPatientProfile(actor) : forbidden();
            case "PATIENT_LOOKUP":
                return isReceptionist(role) ? ServerDatabase.lookupPatient(data) : forbidden();
            case "GET_ALL_APPOINTMENTS":
                return isReceptionist(role) ? ServerDatabase.getAllAppointments(data.optString("date")) : forbidden();
            case "NOTIFICATION_LIST":
                return ServerDatabase.getNotifications(accountId);
            case "FOLLOW_UP_LIST":
                return "PATIENT".equals(role) || isReceptionist(role) ? ServerDatabase.listFollowUps(actor) : forbidden();
            case "HANDOVER_GET":
                return isReceptionist(role) ? ServerDatabase.getHandover() : forbidden();
            case "EMPLOYEE_LIST":
                return Set.of("OWNER", "HR_MANAGER", "ACCOUNTANT").contains(role)
                        ? ClinicOperations.employeeList(!"HR_MANAGER".equals(role)) : forbidden();
            case "ASSET_LIST":
                return Set.of("FACILITY", "NURSE", "OPS_MANAGER", "OWNER").contains(role)
                        ? ClinicOperations.listAssets() : forbidden();
            case "PROPOSAL_LIST":
                return Set.of("FACILITY", "NURSE", "OPS_MANAGER", "OWNER", "ACCOUNTANT").contains(role)
                        ? ClinicOperations.proposalList(actor) : forbidden();
            case "PAYROLL_LIST":
                return Set.of("ACCOUNTANT", "OPS_MANAGER", "OWNER").contains(role)
                        ? ClinicOperations.list(ClinicOperations.payroll) : forbidden();
            case "CATALOG_LIST":
                return ok().put("data", ClinicStore.catalog());
            case "ROOM_LIST":
                return ok().put("data", ClinicStore.rooms());
            case "SYSTEM_HEALTH":
                return ClinicMetrics.health();
            case "REPORT_SUMMARY":
                return auditedRead(action, data, requestId, actor, ServerDatabase.getSummary(data, actor));
            case "PAYMENT_ADJUSTMENT_LIST":
                return ServerDatabase.listAdjustments();
            case "BILLING_QUEUE":
                return "ACCOUNTANT".equals(role) ? ServerDatabase.getBillingQueue(data.optString("date")) : forbidden();
            case "INVOICE_GET":
                return "ACCOUNTANT".equals(role) ? ServerDatabase.getInvoice(data.optInt("appointmentId")) : forbidden();
            case "CLINICAL_NURSE_QUEUE":
                return "NURSE".equals(role) ? ServerDatabase.getNurseQueue(accountId) : forbidden();
            case "CLINICAL_SERVICE_QUEUE":
                return ServerDatabase.nurseServiceQueue(actor);
            case "SERVICE_LIST":
                return "DOCTOR".equals(role) && ServerDatabase.canReadRecord(actor, data.optInt("appointmentId"))
                        ? ServerDatabase.servicesForVisit(data.optInt("appointmentId")) : forbidden();
            case "CLINICAL_GET_CONTEXT":
                return "DOCTOR".equals(role) && ServerDatabase.canReadRecord(actor, data.optInt("appointmentId"))
                        ? ServerDatabase.getClinicalContext(data.optInt("appointmentId")) : forbidden();
            case "REFERRAL_GET":
                return ServerDatabase.referralView(data.optInt("appointmentId"), actor);
            case "GET_MEDICAL_RECORD":
                return ServerDatabase.canReadRecord(actor, data.optInt("appointmentId"))
                        ? ServerDatabase.getMedicalRecord(data.optInt("appointmentId"))
                        : error("NOT_FOUND", "Không tìm thấy hồ sơ khám.");
            case "ACCOUNT_LIST":
                return java.util.Set.of("OWNER", "ADMIN").contains(role) ? ServerDatabase.getAccounts(actor) : forbidden();
            case "GET_AUDIT_LOGS":
                return auditedRead(action, data, requestId, actor, ServerDatabase.getAuditLogs(data));
            case "APPOINTMENT_CREATE":
            case "APPOINTMENT_CANCEL":
            case "APPOINTMENT_RESCHEDULE":
            case "APPOINTMENT_CHECK_IN":
            case "APPOINTMENT_UPDATE_STATUS":
            case "MEDICAL_RECORD_FINALIZE":
            case "CLINICAL_SAVE_VITALS":
            case "INVOICE_CREATE":
            case "PAYMENT_CREATE":
            case "MEDICAL_RECORD_AMEND":
            case "CLINIC_SET_CANCELLATION_HOURS":
            case "PAYMENT_ADJUSTMENT_REQUEST":
            case "PAYMENT_ADJUSTMENT_REVIEW":
            case "PAYMENT_ADJUSTMENT_APPLY":
            case "ACCOUNT_CREATE_EMPLOYEE":
            case "ACCOUNT_SET_LOCK":
            case "ACCOUNT_SET_ROLE":
            case "AVAILABILITY_SET":
            case "SHIFT_ASSIGN":
            case "SHIFT_SUPPORT_ASSIGN":
            case "SHIFT_SUPPORT_REPLACE":
            case "SUPPORT_AVAILABILITY_SET":
            case "SHIFT_REPLACE":
            case "NOTIFICATION_MARK_READ":
            case "PATIENT_PROFILE_UPDATE":
            case "REFERRAL_CREATE":
            case "HANDOVER_CREATE":
            case "HANDOVER_ACCEPT":
            case "SERVICE_ORDER_CREATE":
            case "SERVICE_ORDER_COMPLETE":
            case "SERVICE_ORDER_PREPARE":
            case "SERVICE_ORDER_CANCEL":
            case "CATALOG_SERVICE_SAVE":
            case "ROOM_SAVE":
            case "EMPLOYEE_SAVE":
            case "EMPLOYEE_SET_RATE":
            case "ASSET_ADD":
            case "ASSET_COUNT":
            case "PROPOSAL_EXPENSE":
            case "ASSET_SET_STATUS":
            case "PROPOSAL_CREATE":
            case "PROPOSAL_REVIEW":
            case "SHIFT_LOCK":
            case "PAYROLL_PREPARE":
            case "PAYROLL_TRANSITION":
            case "FOLLOW_UP_CONTACT":
                return mutate(action, data, requestId, actor, clientAddress);
            default:
                return error("VALIDATION_ERROR", "Hành động không hợp lệ.");
        }
    }

    private static JSONObject auditedRead(String action, JSONObject data, String requestId, JSONObject actor, JSONObject response) {
        if (success(response)) {
            ServerDatabase.logAudit(actor.optInt("id"), actor.optString("fullName"), actor.optString("role"), action,
                    "Tra cứu dữ liệu theo quyền", requestId, data.optInt("objectId"), null, null);
            ServerDatabase.save(0, null, null);
        }
        return response;
    }

    private static JSONObject mutate(String action, JSONObject data, String requestId,
                                     JSONObject actor, String clientAddress) {
        String role = actor.optString("role");
        int accountId = actor.optInt("id");
        int appointmentId = data.optInt("appointmentId");
        String previous = ClinicStore.processedAction(accountId, requestId);
        if (previous != null) {
            return error(action.equals(previous) ? "DUPLICATE_REQUEST" : "CONFLICT",
                    "Mã yêu cầu đã được dùng. Hãy tải lại dữ liệu.");
        }

        JSONObject result;
        int targetAccount = data.optInt("accountId");
        boolean appointmentAudit = APPOINTMENT_AUDIT_ACTIONS.contains(action);
        JSONObject before = appointmentAudit && !"APPOINTMENT_CREATE".equals(action)
                ? ServerDatabase.appointmentAuditState(appointmentId) : null;
        switch (action) {
            case "CATALOG_SERVICE_SAVE":
                result = ClinicCatalog.stageService(data);
                break;
            case "ROOM_SAVE":
                result = ClinicCatalog.stageRoom(data);
                break;
            case "EMPLOYEE_SAVE":
                if (!"HR_MANAGER".equals(role)) return forbidden();
                result = ClinicOperations.saveEmployee(data);
                break;
            case "EMPLOYEE_SET_RATE":
                if (!"OWNER".equals(role)) return forbidden();
                result = ClinicOperations.setRate(data.optInt("id"), data.optLong("shiftRate"));
                break;
            case "ASSET_ADD":
                if (!Set.of("FACILITY", "OPS_MANAGER").contains(role)) return forbidden();
                result = ClinicOperations.addAsset(data);
                break;
            case "ASSET_COUNT":
                result = ClinicOperations.changeAssetQuantity(data);
                break;
            case "PROPOSAL_EXPENSE":
                result = ClinicOperations.recordProposalExpense(data, actor);
                break;
            case "ASSET_SET_STATUS":
                if (!Set.of("FACILITY", "OPS_MANAGER", "NURSE").contains(role)) return forbidden();
                if ("NURSE".equals(role) && data.has("maintenanceDueDate")) return forbidden();
                result = ClinicOperations.changeAsset(data);
                break;
            case "PROPOSAL_CREATE":
                if (!Set.of("FACILITY", "NURSE").contains(role)) return forbidden();
                result = ClinicOperations.propose(data, actor);
                break;
            case "PROPOSAL_REVIEW":
                if (!"OWNER".equals(role)) return forbidden();
                result = ClinicOperations.reviewProposal(data, actor);
                break;
            case "SHIFT_LOCK":
                if (!"OPS_MANAGER".equals(role)) return forbidden();
                result = ClinicOperations.lockShift(data.optInt("id"));
                break;
            case "PAYROLL_PREPARE":
                if (!"ACCOUNTANT".equals(role)) return forbidden();
                result = ClinicOperations.preparePayroll(data, actor);
                break;
            case "PAYROLL_TRANSITION":
                String target = data.optString("status");
                if (!role.equals(Map.of("REVIEWED", "OPS_MANAGER", "APPROVED", "OWNER",
                        "PAID", "ACCOUNTANT").get(target))) return forbidden();
                result = ClinicOperations.changePayroll(data.optInt("id"), actor, target, data.optString("note"));
                break;
            case "AVAILABILITY_SET":
                if (!"DOCTOR".equals(role)) return forbidden();
                result = ClinicSchedule.setAvailability(ServerDatabase.doctorForUser(accountId), data, ServerDatabase.today());
                break;
            case "FOLLOW_UP_CONTACT":
                if (!isReceptionist(role)) return forbidden();
                result = ServerDatabase.logFollowUpContact(data.optInt("planId"), data.optString("note"), actor);
                break;
            case "HANDOVER_CREATE":
                if (!isReceptionist(role)) return forbidden();
                result = ServerDatabase.submitHandover(actor, data.optString("notes"));
                break;
            case "HANDOVER_ACCEPT":
                if (!isReceptionist(role)) return forbidden();
                result = ServerDatabase.acceptHandover(data.optInt("handoverId"), actor);
                break;
            case "SERVICE_ORDER_PREPARE":
                if (!ServerDatabase.canAssistService(appointmentId, actor)) return forbidden();
                result = ServerDatabase.prepareService(appointmentId, data.optInt("orderId"), actor);
                break;
            case "SERVICE_ORDER_CANCEL":
            case "SERVICE_ORDER_CREATE":
            case "SERVICE_ORDER_COMPLETE":
                if ("DOCTOR".equals(role) ? !ServerDatabase.canReadRecord(actor, appointmentId)
                                          : !ServerDatabase.canAssistService(appointmentId, actor)) return forbidden();
                result = switch (action) {
                    case "SERVICE_ORDER_CREATE" -> ServerDatabase.orderService(appointmentId, data.optInt("serviceId"), data, actor);
                    case "SERVICE_ORDER_CANCEL" -> ServerDatabase.cancelService(appointmentId, data.optInt("orderId"), data.optString("reason"));
                    default -> ServerDatabase.completeService(appointmentId, data.optInt("orderId"), data, actor);
                };
                break;
            case "REFERRAL_CREATE":
                if (!"DOCTOR".equals(role) || !ServerDatabase.canReadRecord(actor, appointmentId)) return forbidden();
                result = ServerDatabase.refer(data);
                break;
            case "PATIENT_PROFILE_UPDATE":
                if (!"PATIENT".equals(role)) return forbidden();
                result = ServerDatabase.updatePatientProfile(actor, data);
                break;
            case "NOTIFICATION_MARK_READ":
                result = ServerDatabase.markNotifications(accountId, data.optInt("notificationId", -1));
                break;
            case "SHIFT_SUPPORT_ASSIGN":
                result = ClinicStaffing.assign(data);
                break;
            case "SHIFT_SUPPORT_REPLACE":
                result = ClinicStaffing.replace(data, actor);
                break;
            case "SUPPORT_AVAILABILITY_SET":
                result = ClinicStaffing.reportAvailability(data, actor);
                break;
            case "SHIFT_REPLACE":
                if (!"OPS_MANAGER".equals(role)) return forbidden();
                result = ServerDatabase.replaceDoctor(data);
                break;
            case "SHIFT_ASSIGN":
                if (!isReceptionist(role) && !"HR_MANAGER".equals(role)) return forbidden();
                result = ClinicSchedule.assign(data, ServerDatabase.today());
                break;
            case "ACCOUNT_CREATE_EMPLOYEE":
                result = ServerDatabase.issueEmployeeAccount(data);
                break;
            case "ACCOUNT_SET_LOCK":
                if (!java.util.Set.of("OWNER", "ADMIN").contains(role)) return forbidden();
                if (!(data.opt("locked") instanceof Boolean)) return error("VALIDATION_ERROR", "Thiếu trạng thái khóa.");
                result = ServerDatabase.setAccountLock(targetAccount, data.optBoolean("locked"), actor);
                break;
            case "ACCOUNT_SET_ROLE":
                if (!"OWNER".equals(role)) return forbidden();
                result = ServerDatabase.setAccountRole(targetAccount, data.optString("role"), actor);
                break;
            case "APPOINTMENT_CREATE":
                if (!"PATIENT".equals(role) && !isReceptionist(role)) return forbidden();
                result = ServerDatabase.bookAppointment(data, actor);
                break;
            case "APPOINTMENT_RESCHEDULE":
                if (!"PATIENT".equals(role) && !isReceptionist(role)) return forbidden();
                result = ServerDatabase.rescheduleAppointment(data, actor);
                break;
            case "APPOINTMENT_CANCEL":
                if (!"PATIENT".equals(role) && !isReceptionist(role)) return forbidden();
                result = ServerDatabase.cancelAppointment(appointmentId, data.optString("reason"), actor);
                break;
            case "APPOINTMENT_CHECK_IN":
                if (!isReceptionist(role)) return forbidden();
                result = ServerDatabase.checkInPatient(appointmentId);
                break;
            case "APPOINTMENT_UPDATE_STATUS":
                if (!"DOCTOR".equals(role) || !ServerDatabase.canReadRecord(actor, appointmentId)) return forbidden();
                result = ServerDatabase.updateStatus(appointmentId, data.optString("status"));
                break;
            case "INVOICE_CREATE":
                if (!"ACCOUNTANT".equals(role)) return forbidden();
                result = ServerDatabase.createInvoice(appointmentId, actor);
                break;
            case "MEDICAL_RECORD_AMEND":
                result = ServerDatabase.amendVisit(appointmentId, data, actor);
                break;
            case "CLINIC_SET_CANCELLATION_HOURS":
                result = ServerDatabase.setCancellationHours(data);
                break;
            case "PAYMENT_ADJUSTMENT_REQUEST":
                result = ServerDatabase.requestAdjustment(data, actor);
                break;
            case "PAYMENT_ADJUSTMENT_REVIEW":
                result = ServerDatabase.reviewAdjustment(data, actor);
                break;
            case "PAYMENT_ADJUSTMENT_APPLY":
                result = ServerDatabase.applyAdjustment(data, actor);
                break;
            case "PAYMENT_CREATE":
                if (!"ACCOUNTANT".equals(role)) return forbidden();
                result = ServerDatabase.payInvoice(appointmentId, data, actor);
                break;
            case "CLINICAL_SAVE_VITALS":
                if (!"NURSE".equals(role)) return forbidden();
                result = ServerDatabase.saveVitals(data, actor);
                break;
            case "MEDICAL_RECORD_FINALIZE":
                if (!"DOCTOR".equals(role) || !ServerDatabase.canReadRecord(actor, appointmentId)) return forbidden();
                result = ServerDatabase.saveMedicalRecord(data);
                break;
            default:
                return forbidden();
        }
        if (success(result)) {
            boolean accountChange = action.equals("ACCOUNT_SET_LOCK") || action.equals("ACCOUNT_SET_ROLE");
            int objectId = accountChange ? targetAccount : result.optInt("objectId", result.optInt("appointmentId", appointmentId));
            JSONObject after = appointmentAudit ? ServerDatabase.appointmentAuditState(objectId) : result.optJSONObject("after");
            if (!"NOTIFICATION_MARK_READ".equals(action)) ServerDatabase.logAudit(accountId, actor.optString("fullName"), role, action,
                    "Đối tượng #" + objectId, requestId, objectId, appointmentAudit ? before : result.optJSONObject("before"), after, clientAddress);
            ServerDatabase.save(accountId, requestId, action);
            if (accountChange) SESSIONS.values().removeIf(session -> session.accountId == targetAccount);
        }
        if ("ACCOUNT_SET_ROLE".equals(action) && "FORBIDDEN".equals(result.optString("errorCode"))) {
            auditDeniedRoleChange(actor, targetAccount, requestId, clientAddress);
        }
        return result;
    }

    private static void auditDeniedRoleChange(JSONObject actor, int targetAccount, String requestId, String clientAddress) {
        ServerDatabase.logAudit(actor.optInt("id"), actor.optString("fullName"), actor.optString("role"),
                "ACCOUNT_SET_ROLE_DENIED", "Từ chối thay đổi vai trò.", requestId, targetAccount, null, null, clientAddress);
        ServerDatabase.save(0, null, null);
    }

    private static JSONObject otpAction(String action, JSONObject data, long now) {
        boolean register = action.contains("REGISTER");
        String purpose = register ? "REGISTER" : "RESET";
        String target = data.optString(register ? "phone" : "account").trim().toLowerCase(java.util.Locale.ROOT);
        if (target.isBlank() || target.length() > 254 || (register && !target.matches("(0|\\+84)[35789][0-9]{8}"))) {
            return error("VALIDATION_ERROR", "Thông tin xác minh không hợp lệ.");
        }
        if (register && target.startsWith("+84")) target = "0" + target.substring(3);
        JSONObject existing = ServerDatabase.findAccount(target);
        if (action.endsWith("_REQUEST")) {
            return TestOtp.request(purpose, target, register ? existing == null : existing != null);
        }
        String password = data.optString("password");
        String name = data.optString("fullName").trim();
        String email = data.optString("email").trim();
        if (!validNewPassword(password) || (register && (name.isBlank() || name.length() > 150
                || email.length() > 254 || (!email.isEmpty() && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))))) {
            return error("VALIDATION_ERROR", "Kiểm tra họ tên, email và mật khẩu từ 8 đến 128 ký tự.");
        }
        if (!TestOtp.verify(purpose, target, data.optString("challengeId"), data.optString("otp"))) {
            return error("VALIDATION_ERROR", "Mã OTP không đúng hoặc đã hết hạn.");
        }
        if (register) {
            data.put("phone", target).put("email", email).put("fullName", name);
            JSONObject result = ServerDatabase.register(data);
            if (!success(result)) return result;
            JSONObject account = result.optJSONObject("user");
            logAccountAction(account, "AUTH_REGISTER");
            return ok();
        }
        if (existing == null) return error("VALIDATION_ERROR", "Thông tin xác minh không hợp lệ.");
        return changePassword(existing, password, "AUTH_RESET_PASSWORD");
    }

    private static JSONObject changePassword(JSONObject account, String password, String action) {
        int accountId = account.optInt("id");
        ServerDatabase.changePassword(accountId, password);
        logAccountAction(account, action);
        SESSIONS.values().removeIf(session -> session.accountId == accountId);
        return ok();
    }

    private static void logAccountAction(JSONObject account, String action) {
        ServerDatabase.logAudit(account.optInt("id"), account.optString("fullName"),
                account.optString("role"), action, "Cập nhật thông tin xác thực.");
        ServerDatabase.save(0, null, null);
    }

    private static boolean validNewPassword(String password) {
        return password.length() >= 8 && password.length() <= 128;
    }

    private static JSONObject issueSession(JSONObject response, long now) {
        Iterator<Session> iterator = SESSIONS.values().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().expiresAt <= now) iterator.remove();
        }
        if (SESSIONS.size() >= 1024) return error("RATE_LIMIT", "Máy chủ đã đạt giới hạn phiên.");
        String token = UUID.randomUUID().toString();
        JSONObject user = response.optJSONObject("user");
        SESSIONS.put(token, new Session(user.optInt("id"), now + SESSION_SECONDS));
        response.put("token", token);
        JSONObject authData = new JSONObject();
        authData.put("user", user);
        authData.put("token", token);
        response.put("data", authData);
        return response;
    }

    static JSONObject envelope(String requestId, JSONObject response) {
        response.put("requestId", validId(requestId) ? requestId : "");
        response.put("serverTime", Instant.now().toString());
        if (response.opt("data") == null) response.put("data", new JSONObject());
        if (response.opt("errorCode") == null) response.put("errorCode", success(response) ? "OK" : "BUSINESS_RULE");
        if (response.opt("message") == null) response.put("message", "");
        return response;
    }

    static JSONObject ok() {
        JSONObject result = new JSONObject();
        result.put("status", "SUCCESS");
        return result;
    }

    static JSONObject error(String code, String message) {
        JSONObject result = new JSONObject();
        result.put("status", "ERROR");
        result.put("errorCode", code);
        result.put("message", message);
        return result;
    }

    private static JSONObject forbidden() {
        return error("FORBIDDEN", "Bạn không có quyền thực hiện thao tác này.");
    }

    private static boolean success(JSONObject response) {
        return "SUCCESS".equals(response.optString("status"));
    }

    private static boolean validId(String value) {
        return value.matches("[A-Za-z0-9_-]{16,80}");
    }

    private static boolean isReceptionist(String role) {
        return "STAFF".equals(role) || "RECEPTIONIST".equals(role);
    }

    private static final class Session {
        final int accountId;
        final long expiresAt;

        private long window;
        private int count;

        boolean allow(long second) {
            long bucket = Math.floorDiv(second, 10);
            if (window != bucket) {
                window = bucket;
                count = 0;
            }
            return ++count <= 120;
        }

        Session(int accountId, long expiresAt) {
            this.accountId = accountId;
            this.expiresAt = expiresAt;
        }
    }

    private static final class FailureWindow {
        final long expiresAt;
        int attempts;

        FailureWindow(long expiresAt) {
            this.expiresAt = expiresAt;
        }
    }
}
