package com.phongkham.app.network;

import com.phongkham.app.models.Appointment;
import com.phongkham.app.models.Doctor;
import com.phongkham.app.models.Specialty;
import com.phongkham.app.models.PrescriptionItem;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class ClinicApi {
    private ClinicApi() {}

    public interface CatalogCallback<T> {
        void onLoaded(List<T> rows);
        void onError(String message);
    }

    public static void consultationServices(int specialtyId, CatalogCallback<JSONObject> callback) {
        JSONObject data = new JSONObject();
        try {
            data.put("specialtyId", specialtyId);
        } catch (JSONException invalid) {
            callback.onError("Không thể gửi chuyên khoa.");
            return;
        }
        TcpClient.sendRequest("GET_CONSULTATION_SERVICES", data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                JSONArray raw = response.optJSONArray("data");
                List<JSONObject> entries = new ArrayList<>();
                for (int i = 0; raw != null && i < raw.length(); i++) {
                    JSONObject item = raw.optJSONObject(i);
                    if (item != null && item.optBoolean("inHouse")) entries.add(item);
                }
                callback.onLoaded(entries);
            }
            @Override public void onError(String message) { callback.onError(message); }
        });
    }

    public static void listDoctors(CatalogCallback<Doctor> callback) {
        TcpClient.sendRequest("GET_DOCTORS", null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                List<Doctor> doctors = new ArrayList<>();
                JSONArray rows = response.optJSONArray("data");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    Doctor doctor = new Doctor(row.optInt("id"), row.optInt("userId"), row.optString("fullName"),
                            row.optInt("specialtyId"), row.optString("specialtyName"), row.optString("degree"),
                            row.optInt("experienceYears"), row.optDouble("consultationFee"), (float) row.optDouble("rating"),
                            row.optString("bio"));
                    doctor.setWorkingDays(row.optString("workingDays"));
                    doctors.add(doctor);
                }
                callback.onLoaded(doctors);
            }
            @Override public void onError(String message) { callback.onError(message); }
        });
    }

    public static void listSpecialties(CatalogCallback<Specialty> callback) {
        TcpClient.sendRequest("GET_SPECIALTIES", null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                List<Specialty> specialties = new ArrayList<>();
                JSONArray rows = response.optJSONArray("data");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    Specialty item = new Specialty();
                    item.setId(row.optInt("id"));
                    item.setName(row.optString("name"));
                    item.setDescription(row.optString("description"));
                    specialties.add(item);
                }
                callback.onLoaded(specialties);
            }
            @Override public void onError(String message) { callback.onError(message); }
        });
    }

    public interface ListCallback {
        void onLoaded(List<Appointment> appointments);
        void onError(String message);
    }

    public static void listAppointments(String action, String date, ListCallback callback) {
        final JSONObject data = new JSONObject();
        try {
            if (date != null) data.put("date", date);
        } catch (JSONException e) {
            callback.onError("Không thể gửi bộ lọc ngày khám.");
            return;
        }
        TcpClient.sendRequest(action, data, new TcpClient.ResponseCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                JSONArray rows = response.optJSONArray("data");
                List<Appointment> appointments = new ArrayList<>();
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row != null) appointments.add(readAppointment(row));
                }
                callback.onLoaded(appointments);
            }

            @Override public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    public static void appointmentAction(String action, int id, String field, String value,
                                         TcpClient.ResponseCallback callback) {
        JSONObject data = new JSONObject();
        try {
            data.put("appointmentId", id);
            if (field != null) data.put(field, value);
        } catch (JSONException e) {
            callback.onError("Không thể gửi thông tin lịch hẹn.");
            return;
        }
        TcpClient.sendRequest(action, data, callback);
    }

    public static List<PrescriptionItem> readPrescription(JSONArray rows) {
        List<PrescriptionItem> result = new ArrayList<>();
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null) result.add(new PrescriptionItem(row.optString("name"), row.optInt("quantity"),
                    row.optString("unit"), row.optString("dosage"), row.optString("instructions")));
        }
        return result;
    }

    private static Appointment readAppointment(JSONObject row) {
        Appointment a = new Appointment();
        a.setId(row.optInt("id"));
        a.setAppointmentCode(row.optString("appointmentCode"));
        a.setPatientId(row.optInt("patientId"));
        a.setPatientName(row.optString("patientName"));
        a.setPatientPhone(row.optString("patientPhone"));
        a.setDoctorId(row.optInt("doctorId"));
        a.setDoctorName(row.optString("doctorName"));
        a.setSpecialtyName(row.optString("specialtyName"));
        a.setAppointmentDate(row.optString("appointmentDate"));
        a.setTimeSlot(row.optString("timeSlot"));
        a.setRoomCode(row.optString("roomCode"));
        a.setSymptoms(row.optString("symptoms"));
        a.setStatus(row.optString("status"));
        a.setAppointmentType(row.optString("appointmentType"));
        a.setQueueNumber(row.optInt("queueNumber"));
        a.setCallCount(row.optInt("callCount"));
        a.setArrivalTime(row.optString("arrivalTime"));
        a.setCancelReason(row.optString("cancelReason"));
        a.setFee(row.optDouble("fee", 0));
        a.setPaid(row.optBoolean("isPaid"));
        a.setCreatedAt(row.optString("createdAt"));
        return a;
    }
}
