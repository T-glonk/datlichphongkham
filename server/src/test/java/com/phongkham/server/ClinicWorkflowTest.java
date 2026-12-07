package com.phongkham.server;

import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.Assert.*;

public class ClinicWorkflowTest {
    @ClassRule public static final TemporaryFolder DATABASE = new TemporaryFolder();

    @BeforeClass
    public static void initialize() {
        System.setProperty("clinic.db", DATABASE.getRoot().toPath().resolve("clinic.db").toString());
        ServerDatabase.clock = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
        ServerDatabase.init();
    }

    @Test
    public void bookingAndPaymentTraverseAssignedRoles() {
        String patient = login("benhnhan@gmail.com");
        String receptionist = login("letan@gmail.com");
        String nurse = login("dieuduong@phongkham.test");
        String doctor = login("bacsi@gmail.com");
        String accountant = login("ketoan@phongkham.test");
        String bookingId = UUID.randomUUID().toString();
        JSONObject booking = new JSONObject().put("doctorId", 1).put("specialtyId", 1)
                .put("appointmentDate", "2026-11-30").put("timeSlot", "08:00 - 08:30")
                .put("symptoms", "Dữ liệu kiểm thử");
        var slots = call("GET_AVAILABLE_SLOTS", patient, new JSONObject().put("doctorId", 1)
                .put("date", booking.getString("appointmentDate"))).getJSONArray("data");
        int assignmentId = 0;
        for (int i = 0; i < slots.length(); i++) {
            JSONObject slot = slots.getJSONObject(i);
            if (booking.getString("timeSlot").equals(slot.getString("slotTime"))) {
                assignmentId = slot.getInt("assignmentId");
                break;
            }
        }
        assertTrue(assignmentId > 0);
        JSONObject stale = new JSONObject(booking.toString()).put("assignmentId", Integer.MAX_VALUE);
        assertEquals("CONFLICT", call("APPOINTMENT_CREATE", patient, stale).getString("errorCode"));
        booking.put("assignmentId", assignmentId);
        booking.remove("doctorId");
        booking.remove("specialtyId");
        JSONObject booked = call("APPOINTMENT_CREATE", patient, booking, bookingId);
        assertOk(booked);
        JSONObject bookedVisit = booked.getJSONObject("data");
        int appointmentId = bookedVisit.getInt("id");
        assertEquals("BOOKED", bookedVisit.getString("status"));
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + ClinicStore.databasePath());
             var query = connection.prepareStatement("""
                     SELECT a.*, c.email AS creator_email
                     FROM appointments a JOIN accounts c ON c.id = a.created_by
                     WHERE a.appointment_id=?
                     """)) {
            query.setInt(1, appointmentId);
            try (var row = query.executeQuery()) {
                assertTrue(row.next());
                assertEquals(bookedVisit.getInt("serviceId"), row.getInt("service_id"));
                assertEquals(bookedVisit.getInt("assignmentId"), row.getInt("assignment_id"));
                assertEquals("BOOKED", row.getString("status"));
                assertEquals("benhnhan@gmail.com", row.getString("creator_email"));
                assertEquals(bookedVisit.getString("appointmentCode"), row.getString("appointment_code"));
                assertEquals("2026-11-30", row.getString("appointment_date"));
                assertEquals("08:00", row.getString("start_time"));
                assertEquals("08:30", row.getString("end_time"));
                assertEquals("FIRST_VISIT", row.getString("appointment_type"));
                assertEquals("Dữ liệu kiểm thử", row.getString("symptoms"));
            }
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
        assertEquals("DUPLICATE_REQUEST", call("APPOINTMENT_CREATE", patient, booking, bookingId).getString("errorCode"));
        assertEquals("CONFLICT", call("APPOINTMENT_CREATE", patient, booking).getString("errorCode"));

        JSONObject visit = new JSONObject().put("appointmentId", appointmentId);
        String checkInRequest = UUID.randomUUID().toString();
        JSONObject checkedIn = call("APPOINTMENT_CHECK_IN", receptionist, visit, checkInRequest);
        assertTrue(checkedIn.getInt("queueNumber") > 0);
        assertEquals("ARRIVED", checkedIn.getJSONObject("data").getString("status"));
        var auditRows = call("GET_AUDIT_LOGS", login("chuphongkham@gmail.com"), new JSONObject()).getJSONArray("data");
        JSONObject checkInLog = null;
        for (int i = 0; i < auditRows.length(); i++) {
            if (checkInRequest.equals(auditRows.getJSONObject(i).optString("requestId"))) checkInLog = auditRows.getJSONObject(i);
        }
        assertNotNull(checkInLog);
        assertEquals("BOOKED", checkInLog.getJSONObject("before").getString("status"));
        assertEquals("ARRIVED", checkInLog.getJSONObject("after").getString("status"));
        assertFalse(checkInLog.getJSONObject("after").has("symptoms"));
        assertEquals("BUSINESS_RULE", call("APPOINTMENT_CHECK_IN", receptionist, visit).getString("errorCode"));
        JSONObject start = new JSONObject(visit.toString()).put("status", "IN_PROGRESS");
        assertEquals("BUSINESS_RULE", call("APPOINTMENT_UPDATE_STATUS", doctor, start).getString("errorCode"));
        JSONObject measured = new JSONObject(visit.toString()).put("height", 170).put("weight", 65)
                .put("temperature", 36.8).put("heartRate", 70).put("spo2", 98).put("bloodPressure", "120/80");
        assertEquals("VALIDATION_ERROR", call("CLINICAL_SAVE_VITALS", nurse,
                new JSONObject(measured.toString()).put("height", 251)).getString("errorCode"));
        assertEquals("VALIDATION_ERROR", call("CLINICAL_SAVE_VITALS", nurse,
                new JSONObject(measured.toString()).put("weight", 501)).getString("errorCode"));
        assertOk(call("CLINICAL_SAVE_VITALS", nurse, measured));
        assertEquals("IN_PROGRESS", call("APPOINTMENT_UPDATE_STATUS", doctor, start).getJSONObject("data").getString("status"));
        JSONObject ordered = call("SERVICE_ORDER_CREATE", doctor, new JSONObject(visit.toString()).put("serviceId", 1).put("reason", "Chỉ định kiểm thử"));
        assertOk(ordered);
        JSONObject conclusion = new JSONObject(visit.toString()).put("diagnosis", "Kết luận thử nghiệm");
        assertEquals("BUSINESS_RULE", call("MEDICAL_RECORD_FINALIZE", doctor, conclusion).getString("errorCode"));
        assertOk(call("SERVICE_ORDER_COMPLETE", doctor, new JSONObject(visit.toString())
                .put("orderId", ordered.getJSONObject("data").getInt("id")).put("resultText", "Kết quả thực hiện thử nghiệm")));
        assertOk(call("MEDICAL_RECORD_FINALIZE", doctor, conclusion));
        assertEquals("Kết luận thử nghiệm",
                call("GET_MEDICAL_RECORD", patient, visit).getJSONObject("data").getString("diagnosis"));
        assertEquals("FORBIDDEN", call("GET_MEDICAL_RECORD", receptionist, visit).getString("errorCode"));
        assertEquals("FORBIDDEN", call("INVOICE_CREATE", receptionist, visit).getString("errorCode"));
        assertOk(call("INVOICE_CREATE", accountant, visit));
        JSONObject payment = new JSONObject(visit.toString()).put("method", "CASH").put("amount", 350000);
        assertEquals("PAID", call("PAYMENT_CREATE", accountant, payment).getJSONObject("data").getString("status"));
        assertEquals("BUSINESS_RULE", call("PAYMENT_CREATE", accountant, payment).getString("errorCode"));

        ServerDatabase.reload();
        JSONObject saved = call("INVOICE_GET", accountant, visit).getJSONObject("data");
        assertEquals("PAID", saved.getString("status"));
        assertEquals(150000, saved.getLong("serviceFee"));
        assertEquals(350000, saved.getLong("total"));
        assertEquals(2, saved.getJSONArray("items").length());
        assertEquals(1, saved.getJSONArray("receipts").length());
        String owner = login("chuphongkham@gmail.com");
        JSONObject request = new JSONObject().put("paymentId", saved.getJSONArray("receipts").getJSONObject(0).getInt("id"))
                .put("amount", 50000).put("reason", "Kiểm thử điều chỉnh").put("evidence", "CT-TEST-1");
        JSONObject proposed = call("PAYMENT_ADJUSTMENT_REQUEST", accountant, request);
        assertOk(proposed);
        JSONObject refund = new JSONObject().put("id", proposed.getInt("objectId")).put("reference", "REF-TEST-1");
        assertEquals("BUSINESS_RULE", call("PAYMENT_ADJUSTMENT_APPLY", accountant, refund).getString("errorCode"));
        JSONObject review = new JSONObject().put("id", proposed.getInt("objectId")).put("decision", "APPROVED").put("note", "Đã kiểm tra");
        assertEquals("FORBIDDEN", call("PAYMENT_ADJUSTMENT_REVIEW", accountant, review).getString("errorCode"));
        assertOk(call("PAYMENT_ADJUSTMENT_REVIEW", owner, review));
        assertOk(call("PAYMENT_ADJUSTMENT_APPLY", accountant, refund));
        assertEquals("BUSINESS_RULE", call("PAYMENT_ADJUSTMENT_APPLY", accountant, refund).getString("errorCode"));
        JSONObject partial = call("INVOICE_GET", accountant, visit).getJSONObject("data");
        assertEquals("PARTIAL", partial.getString("status"));
        assertEquals(50000, partial.getLong("outstanding"));
        JSONObject transfer = new JSONObject(visit.toString()).put("method", "TRANSFER").put("amount", 50000).put("reference", "BANK-TEST-1");
        assertEquals("VALIDATION_ERROR", call("PAYMENT_CREATE", accountant, transfer).getString("errorCode"));
        assertOk(call("PAYMENT_CREATE", accountant, transfer.put("confirmed", true)));
        assertEquals("PAID", call("INVOICE_GET", accountant, visit).getJSONObject("data").getString("status"));
        assertEquals("DUPLICATE_REQUEST", call("APPOINTMENT_CREATE", patient, booking, bookingId).getString("errorCode"));
    }

    @Test
    public void sharedPhoneRequiresReceptionistVerificationAndKeepsProfilesSeparate() {
        String receptionist = login("letan@gmail.com");
        String phone = "0900999911";
        JSONObject guest = new JSONObject().put("patientName", "Bệnh nhân thử nghiệm thứ nhất")
                .put("patientPhone", phone).put("patientBirthDate", "1992-03-10")
                .put("doctorId", 1).put("specialtyId", 1).put("appointmentDate", "2026-12-05")
                .put("timeSlot", "08:00 - 08:30").put("symptoms", "Kiểm thử hồ sơ");
        JSONObject first = call("APPOINTMENT_CREATE", receptionist, guest).getJSONObject("data");
        int firstId = first.getInt("patientId");
        assertEquals("Khám không hẹn", first.getString("appointmentType"));
        JSONObject second = new JSONObject(guest.toString()).put("patientName", "Bệnh nhân thử nghiệm thứ hai")
                .put("patientBirthDate", "1994-09-15").put("timeSlot", "09:00 - 09:30");
        assertEquals("CONFLICT", call("APPOINTMENT_CREATE", receptionist, second).getString("errorCode"));
        int secondId = call("APPOINTMENT_CREATE", receptionist, second.put("sharedPhoneVerified", true))
                .getJSONObject("data").getInt("patientId");
        assertNotEquals(firstId, secondId);
        ServerDatabase.reload();
        var matches = call("PATIENT_LOOKUP", receptionist, new JSONObject().put("phone", phone)).getJSONArray("data");
        assertEquals(2, matches.length());
        assertEquals("CONFLICT", call("APPOINTMENT_CREATE", receptionist, second).getString("errorCode"));
        JSONObject exact = call("PATIENT_LOOKUP", receptionist, new JSONObject().put("patientCode", "BN-" + secondId));
        assertEquals(secondId, exact.getJSONArray("data").getJSONObject(0).getInt("id"));
        assertEquals("CONFLICT", ServerDatabase.register(new JSONObject().put("phone", phone)
                .put("fullName", guest.getString("patientName"))).getString("errorCode"));
    }

    @Test
    public void accountLockRevokesTheActiveSession() {
        String owner = login("chuphongkham@gmail.com");
        String admin = login("admin@gmail.com");
        String staff = login("letan2@gmail.com");
        JSONObject role = new JSONObject().put("accountId", 8).put("role", "ADMIN");
        assertEquals("FORBIDDEN", call("ACCOUNT_SET_ROLE", admin, role).getString("errorCode"));
        JSONObject lock = new JSONObject().put("accountId", 8).put("locked", true);
        assertOk(call("ACCOUNT_SET_LOCK", owner, lock));
        assertEquals("UNAUTHENTICATED", call("ACCOUNT_LIST", staff, new JSONObject()).getString("errorCode"));
        assertOk(call("ACCOUNT_SET_LOCK", owner, lock.put("locked", false)));
    }

    @Test
    public void rejectedSelfPromotionLeavesAnAuditEvent() {
        String manager = login("nhansu@phongkham.test");
        String owner = login("chuphongkham@gmail.com");
        String requestId = UUID.randomUUID().toString();
        JSONObject change = new JSONObject().put("accountId", 15).put("role", "OWNER");
        assertEquals("FORBIDDEN", call("ACCOUNT_SET_ROLE", manager, change, requestId).getString("errorCode"));
        assertEquals("FORBIDDEN", call("ACCOUNT_LIST", manager, new JSONObject()).getString("errorCode"));
        JSONObject audit = call("GET_AUDIT_LOGS", owner, new JSONObject());
        assertOk(audit);
        var rows = audit.getJSONArray("data");
        boolean logged = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (requestId.equals(row.optString("requestId"))) {
                assertEquals("ACCOUNT_SET_ROLE_DENIED", row.getString("action"));
                assertEquals("HR_MANAGER", row.getString("userRole"));
                assertEquals(15, row.getInt("objectId"));
                logged = true;
            }
        }
        assertTrue(logged);
    }

    @Test
    public void referralClosesTheRecordAndCancelsUnperformedServices() {
        String patient = login("benhnhan@gmail.com");
        String receptionist = login("letan@gmail.com");
        String nurse = login("dieuduong@phongkham.test");
        String doctor = login("bacsi@gmail.com");
        JSONObject booking = new JSONObject().put("doctorId", 1).put("specialtyId", 1)
                .put("appointmentDate", "2026-11-30").put("timeSlot", "09:30 - 10:00").put("symptoms", "Hồ sơ thử nghiệm");
        int visitId = call("APPOINTMENT_CREATE", patient, booking).getJSONObject("data").getInt("id");
        JSONObject visit = new JSONObject().put("appointmentId", visitId);
        assertOk(call("APPOINTMENT_CHECK_IN", receptionist, visit));
        assertOk(call("CLINICAL_SAVE_VITALS", nurse, new JSONObject(visit.toString())
                .put("height", 170).put("weight", 65).put("temperature", 36.8).put("heartRate", 70)
                .put("spo2", 98).put("bloodPressure", "120/80")));
        assertOk(call("APPOINTMENT_UPDATE_STATUS", doctor, new JSONObject(visit.toString()).put("status", "IN_PROGRESS")));
        JSONObject order = call("SERVICE_ORDER_CREATE", doctor,
                new JSONObject(visit.toString()).put("serviceId", 1).put("reason", "Chỉ định kiểm thử"));
        int orderId = order.getJSONObject("data").getInt("id");
        JSONObject referral = new JSONObject(visit.toString()).put("reason", "Lý do thử nghiệm riêng")
                .put("urgency", "OUTSIDE_CAPACITY");
        assertEquals("VALIDATION_ERROR", call("REFERRAL_CREATE", doctor, referral).getString("errorCode"));
        JSONObject result = call("REFERRAL_CREATE", doctor, referral.put("destination", "Cơ sở tiếp nhận thử nghiệm"));
        assertEquals("REFERRED", result.getJSONObject("data").getString("status"));
        assertEquals(orderId, result.getJSONObject("after").getJSONArray("cancelledOrderIds").getInt(0));
        ServerDatabase.reload();
        assertEquals("REFERRED", call("GET_MEDICAL_RECORD", patient, visit).getJSONObject("data").getString("status"));
        assertEquals("OUTSIDE_CAPACITY", call("REFERRAL_GET", patient, visit).getJSONObject("data").getString("urgency"));
        var notifications = call("NOTIFICATION_LIST", receptionist, new JSONObject()).getJSONArray("data");
        assertTrue(notifications.toString().contains("Cần hỗ trợ thủ tục chuyển viện"));
        assertFalse(notifications.toString().contains("Lý do thử nghiệm riêng"));
    }

    @Test
    public void tcpResendAfterDisconnectCommitsOnlyOnceAndHandlesBadFrames() throws Exception {
        String patient = login("benhnhan@gmail.com");
        String requestId = UUID.randomUUID().toString();
        JSONObject booking = new JSONObject().put("doctorId", 1).put("specialtyId", 1)
                .put("appointmentDate", "2026-12-06").put("timeSlot", "10:30 - 11:00").put("symptoms", "Kiểm thử TCP");
        JSONObject request = new JSONObject().put("version", 1).put("requestId", requestId)
                .put("timestamp", Instant.now().toString()).put("action", "APPOINTMENT_CREATE").put("token", patient)
                .put("data", booking);
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (ServerSocket listener = new ServerSocket(0, 3, InetAddress.getLoopbackAddress())) {
            var worker = executor.submit(() -> {
                for (int i = 0; i < 3; i++) ServerMain.serve(listener.accept());
                return null;
            });
            byte[] rawRequest = (request + "\n").getBytes(StandardCharsets.UTF_8);
            try (Socket first = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
                first.getOutputStream().write(rawRequest);
                first.shutdownOutput();
            }
            try (Socket retry = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
                retry.setSoTimeout(5000);
                var in = new BufferedReader(new InputStreamReader(retry.getInputStream(), StandardCharsets.UTF_8));
                retry.getOutputStream().write("{invalid}\n".getBytes(StandardCharsets.UTF_8));
                assertEquals("VALIDATION_ERROR", new JSONObject(in.readLine()).getString("errorCode"));
                retry.getOutputStream().write(rawRequest);
                JSONObject replay = new JSONObject(in.readLine());
                assertEquals(requestId, replay.getString("requestId"));
                assertEquals("DUPLICATE_REQUEST", replay.getString("errorCode"));
            }
            try (Socket oversized = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
                oversized.setSoTimeout(5000);
                oversized.getOutputStream().write(new byte[64 * 1024 + 1]);
                assertEquals(-1, oversized.getInputStream().read());
            }
            worker.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        var visits = call("APPOINTMENT_LIST_OWN", patient, new JSONObject()).getJSONArray("data");
        int matching = 0;
        for (int i = 0; i < visits.length(); i++) {
            JSONObject visit = visits.getJSONObject(i);
            if (booking.getString("appointmentDate").equals(visit.getString("appointmentDate"))
                    && booking.getString("timeSlot").equals(visit.getString("timeSlot"))) matching++;
        }
        assertEquals(1, matching);
    }

    @Test
    public void reschedulingKeepsTheCodeAndCancellationReleasesTheSlot() {
        String patient = login("benhnhan@gmail.com");
        JSONObject request = new JSONObject().put("doctorId", 1).put("specialtyId", 1)
                .put("appointmentDate", "2026-12-01").put("timeSlot", "08:00 - 08:30").put("symptoms", "Kiểm thử");
        JSONObject created = call("APPOINTMENT_CREATE", patient, request);
        assertOk(created);
        int id = created.getJSONObject("data").getInt("id");
        JSONObject change = new JSONObject(request.toString()).put("appointmentId", id)
                .put("timeSlot", "08:30 - 09:00").put("reason", "Đổi giờ thử nghiệm");
        JSONObject moved = call("APPOINTMENT_RESCHEDULE", patient, change);
        assertOk(moved);
        assertEquals(created.getString("appointmentCode"), moved.getString("appointmentCode"));
        assertOk(call("APPOINTMENT_CANCEL", patient, new JSONObject().put("appointmentId", id).put("reason", "Hủy thử nghiệm")));
        assertOk(call("APPOINTMENT_CREATE", patient, request.put("timeSlot", "08:30 - 09:00")));
    }

    @Test
    public void replacementRejectsTheWrongSpecialtyAndMovesFutureBookings() {
        String doctor = login("bacsi@gmail.com");
        String manager = login("vanhanh@phongkham.test");
        String patient = login("benhnhan@gmail.com");
        String date = "2026-12-02";
        JSONObject created = call("APPOINTMENT_CREATE", patient, new JSONObject().put("doctorId", 1).put("specialtyId", 1)
                .put("appointmentDate", date).put("timeSlot", "16:00 - 16:30").put("symptoms", "Kiểm thử"));
        assertOk(created);
        int assignmentId = created.getJSONObject("data").getInt("assignmentId");
        assertOk(call("AVAILABILITY_SET", doctor, new JSONObject().put("date", date).put("shift", "PM")
                .put("available", false).put("reason", "Báo bận thử nghiệm")));
        JSONObject substitution = new JSONObject().put("assignmentId", assignmentId).put("doctorId", 2)
                .put("reason", "Thay ca thử nghiệm");
        assertEquals("BUSINESS_RULE", call("SHIFT_REPLACE", manager, substitution).getString("errorCode"));
        assertOk(call("SHIFT_REPLACE", manager, substitution.put("doctorId", 6)));
        JSONObject res = call("APPOINTMENT_LIST_OWN", patient, new JSONObject());
        var rows = res.getJSONArray("data");
        int appointmentId = created.getJSONObject("data").getInt("id");
        boolean moved = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (row.getInt("id") == appointmentId) moved = row.getInt("doctorId") == 6;
        }
        assertTrue(moved);
    }

    @Test
    public void operationsRequireIndependentApproval() {
        String owner = login("chuphongkham@gmail.com");
        String technician = login("kythuat@phongkham.test");
        String manager = login("vanhanh@phongkham.test");
        JSONObject booked = call("APPOINTMENT_CREATE", login("benhnhan@gmail.com"),
                new JSONObject().put("doctorId", 1).put("specialtyId", 1).put("appointmentDate", "2026-12-08")
                        .put("timeSlot", "08:00 - 08:30").put("symptoms", "Kiểm thử tài sản"));
        assertOk(booked);
        String room = booked.getJSONObject("data").getString("roomCode");
        JSONObject asset = call("ASSET_ADD", technician,
                new JSONObject().put("name", "Thiết bị thử nghiệm").put("room", room).put("quantity", 1));
        assertOk(asset);
        int assetId = asset.getJSONObject("data").getInt("id");
        JSONObject damaged = call("ASSET_SET_STATUS", technician, new JSONObject().put("id", assetId)
                .put("status", "BROKEN").put("note", "Kiểm thử cảnh báo").put("maintenanceDueDate", "2026-11-30"));
        assertOk(damaged);
        assertTrue(damaged.getJSONObject("after").getLong("affectedBookings") > 0);
        assertTrue(call("NOTIFICATION_LIST", manager, new JSONObject()).getJSONArray("data").toString()
                .contains("Tài sản cần được kiểm tra"));
        ClinicProtocol.maintenance();
        ServerDatabase.reload();
        ClinicProtocol.maintenance();
        var managerNotifications = call("NOTIFICATION_LIST", manager, new JSONObject()).getJSONArray("data");
        int maintenanceReminders = 0;
        for (int i = 0; i < managerNotifications.length(); i++) {
            if ("Đến hạn kiểm tra bảo trì".equals(managerNotifications.getJSONObject(i).optString("title"))) {
                maintenanceReminders++;
            }
        }
        assertEquals(1, maintenanceReminders);
        JSONObject proposal = call("PROPOSAL_CREATE", technician, new JSONObject().put("assetId", assetId)
                .put("quantity", 1).put("reason", "Kiểm thử").put("urgency", "NORMAL"));
        assertOk(proposal);
        JSONObject review = new JSONObject().put("id", proposal.getJSONObject("data").getInt("id"))
                .put("decision", "APPROVED").put("note", "Kiểm thử phê duyệt").put("approvedLimit", 300000);
        assertEquals("FORBIDDEN", call("PROPOSAL_REVIEW", technician, review).getString("errorCode"));
        assertOk(call("PROPOSAL_REVIEW", owner, review));

        String accountant = login("ketoan@phongkham.test");
        assertOk(call("EMPLOYEE_SET_RATE", owner, new JSONObject().put("id", 2).put("shiftRate", 100000)));
        Clock original = ServerDatabase.clock;
        try {
            ServerDatabase.clock = Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
            JSONObject select = new JSONObject().put("date", "2026-11-30").put("doctorId", 1);
            var assignments = call("SCHEDULE_LIST", manager, select).getJSONObject("data").getJSONArray("assignments");
            for (int i = 0; i < assignments.length(); i++) {
                assertOk(call("SHIFT_LOCK", manager, new JSONObject().put("id", assignments.getJSONObject(i).getInt("id"))));
            }
            JSONObject period = new JSONObject().put("employeeId", 2).put("from", "2026-11-30").put("to", "2026-11-30");
            JSONObject prepared = call("PAYROLL_PREPARE", accountant, period);
            assertOk(prepared);
            assertEquals(200000, prepared.getJSONObject("data").getLong("total"));
            assertEquals("VALIDATION_ERROR", call("PAYROLL_PREPARE", accountant, period).getString("errorCode"));
            JSONObject transition = new JSONObject().put("id", prepared.getJSONObject("data").getInt("id"))
                    .put("status", "APPROVED").put("note", "Kiểm thử");
            assertEquals("FORBIDDEN", call("PAYROLL_TRANSITION", accountant, transition).getString("errorCode"));
            assertOk(call("PAYROLL_TRANSITION", manager, transition.put("status", "REVIEWED")));
            assertOk(call("PAYROLL_TRANSITION", owner, transition.put("status", "APPROVED")));
            assertOk(call("PAYROLL_TRANSITION", accountant, transition.put("status", "PAID")));
        } finally {
            ServerDatabase.clock = original;
        }
    }

    @Test
    public void backupRestoresAnAuthenticatedAndConsistentCopy() throws Exception {
        java.nio.file.Path directory = DATABASE.newFolder().toPath();
        java.nio.file.Path archive = directory.resolve("clinic.aes");
        java.nio.file.Path restore = directory.resolve("clinic-restored.db");
        var key = new javax.crypto.spec.SecretKeySpec(new byte[32], "AES");
        ClinicBackup.backup(ClinicStore.databasePath(), archive, key);
        byte[] bytes = java.nio.file.Files.readAllBytes(archive);
        assertFalse(new String(bytes, 0, 6, java.nio.charset.StandardCharsets.US_ASCII).startsWith("SQLite"));
        ClinicBackup.restore(archive, restore, key);
        ClinicBackup.verify(restore);
        assertTrue(java.nio.file.Files.size(restore) > 0);
        bytes[bytes.length - 1] ^= 1;
        java.nio.file.Files.write(archive, bytes);
        java.nio.file.Path corrupt = directory.resolve("corrupt.db");
        assertThrows(java.io.IOException.class, () -> ClinicBackup.restore(archive, corrupt, key));
        assertFalse(java.nio.file.Files.exists(corrupt));
    }

    @Test
    public void bookingCapacityRemainsConsistentWithConcurrentRequests() throws Exception {
        String receptionist = login("letan@gmail.com");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        java.util.List<java.util.concurrent.Future<String>> requests = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                final int index = i;
                requests.add(pool.submit(() -> {
                    JSONObject data = new JSONObject().put("doctorId", 1).put("specialtyId", 1)
                            .put("appointmentDate", "2026-12-03").put("timeSlot", "16:00 - 16:30")
                            .put("patientName", "Dữ liệu giả " + index).put("patientPhone", "039120000" + index)
                            .put("symptoms", "Kiểm thử đồng thời");
                    return call("APPOINTMENT_CREATE", receptionist, data).getString("errorCode");
                }));
            }
            int successes = 0;
            for (var request : requests) {
                String result = request.get(15, java.util.concurrent.TimeUnit.SECONDS);
                if ("OK".equals(result)) successes++;
                else assertEquals("CONFLICT", result);
            }
            assertEquals(3, successes);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void morningAndAfternoonReceptionistsSignHandoverSeparately() {
        Clock original = ServerDatabase.clock;
        try {
            ServerDatabase.clock = Clock.fixed(Instant.parse("2026-12-04T07:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
            String morning = login("letan@gmail.com");
            String afternoon = login("letan2@gmail.com");
            JSONObject draft = new JSONObject().put("notes", "Không có ca đang khám");
            assertEquals("FORBIDDEN", call("HANDOVER_CREATE", afternoon, draft).getString("errorCode"));
            JSONObject record = call("HANDOVER_CREATE", morning, draft);
            assertOk(record);
            JSONObject accept = new JSONObject().put("handoverId", record.getInt("objectId"));
            assertEquals("FORBIDDEN", call("HANDOVER_ACCEPT", morning, accept).getString("errorCode"));
            assertOk(call("HANDOVER_ACCEPT", afternoon, accept));
        } finally {
            ServerDatabase.clock = original;
        }
    }

    private static String login(String account) {
        JSONObject response = call("AUTH_LOGIN", "", new JSONObject().put("account", account).put("password", "123456"));
        assertOk(response);
        assertFalse(response.getJSONObject("user").has("passwordHash"));
        return response.getString("token");
    }

    private static JSONObject call(String action, String token, JSONObject data) {
        return call(action, token, data, UUID.randomUUID().toString());
    }

    private static JSONObject call(String action, String token, JSONObject data, String requestId) {
        JSONObject response = ClinicProtocol.handle(new JSONObject().put("version", 1).put("requestId", requestId)
                .put("timestamp", Instant.now().toString()).put("action", action).put("token", token)
                .put("data", data), "127.0.0.1");
        assertEquals(requestId, response.getString("requestId"));
        return response;
    }

    private static void assertOk(JSONObject response) {
        assertEquals(response.optString("message"), "OK", response.getString("errorCode"));
    }
}
