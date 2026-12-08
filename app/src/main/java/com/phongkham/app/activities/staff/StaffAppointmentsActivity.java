package com.phongkham.app.activities.staff;

import android.app.DatePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.phongkham.app.R;
import com.phongkham.app.adapters.AppointmentAdapter;
import com.phongkham.app.models.Appointment;
import com.phongkham.app.models.User;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.network.TcpClient;
import com.phongkham.app.utils.DateTimeUtils;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class StaffAppointmentsActivity extends AppCompatActivity {

    private ImageView ivBack;
    private EditText etStaffSearch, etStaffDateFilter;
    private TextView tvStaffQueueTitle, tvStaffTotalCount, tvStaffEmptyState;
    private RecyclerView rvStaffAppointments;

    private String selectedDate = "";
    private com.phongkham.app.utils.SessionManager session;
    private boolean accountant;
    private List<Appointment> fullAppointmentList = new ArrayList<>();
    private List<Appointment> displayList = new ArrayList<>();
    private AppointmentAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_staff_appointments);


        session = new com.phongkham.app.utils.SessionManager(this);
        accountant = User.ROLE_ACCOUNTANT.equals(session.getRole());
        selectedDate = DateTimeUtils.getToday();

        initViews();
        setupDatePicker();
        setupSearchListener();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        etStaffSearch = findViewById(R.id.etStaffSearch);
        etStaffDateFilter = findViewById(R.id.etStaffDateFilter);
        tvStaffQueueTitle = findViewById(R.id.tvStaffQueueTitle);
        tvStaffTotalCount = findViewById(R.id.tvStaffTotalCount);
        tvStaffEmptyState = findViewById(R.id.tvStaffEmptyState);
        rvStaffAppointments = findViewById(R.id.rvStaffAppointments);

        ivBack.setOnClickListener(v -> goBack());
        if (accountant) {
            ((TextView) findViewById(R.id.tvStaffScreenTitle)).setText("Kế toán · Hóa đơn và thanh toán");
            etStaffSearch.setHint("Tìm theo tên bệnh nhân hoặc mã khám");
        }
        android.view.View schedule = findViewById(R.id.btnStaffSchedule);
        if (accountant) ((android.widget.Button) schedule).setText("Bảng lương");
        schedule.setOnClickListener(v -> startActivity(new Intent(this, accountant
                ? com.phongkham.app.activities.ClinicOperationsActivity.class
                : com.phongkham.app.activities.ClinicScheduleActivity.class)));
        View handover = findViewById(R.id.btnStaffHandover);
        handover.setVisibility(accountant ? View.GONE : View.VISIBLE);
        handover.setOnClickListener(v -> showHandover());
        View followUp = findViewById(R.id.btnStaffFollowUp);
        followUp.setVisibility(accountant ? View.GONE : View.VISIBLE);
        followUp.setOnClickListener(v -> showFollowUps());
        etStaffDateFilter.setText(selectedDate);
        rvStaffAppointments.setLayoutManager(new LinearLayoutManager(this));
    }

    private void setupDatePicker() {
        etStaffDateFilter.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            DatePickerDialog dialog = new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
                Calendar cal = Calendar.getInstance();
                cal.set(year, month, dayOfMonth);
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
                selectedDate = sdf.format(cal.getTime());
                etStaffDateFilter.setText(selectedDate);
                loadAppointments();
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
            dialog.show();
        });
    }

    private void setupSearchListener() {
        etStaffSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterAppointments(s.toString().trim());
            }
            @Override
            public void afterTextChanged(Editable s) {}
        });
    }

    private void loadAppointments() {
        String date = selectedDate;
        ClinicApi.listAppointments(accountant ? "BILLING_QUEUE" : "GET_ALL_APPOINTMENTS", date, new ClinicApi.ListCallback() {
            @Override public void onLoaded(List<Appointment> rows) {
                if (isFinishing() || !date.equals(selectedDate)) return;
                fullAppointmentList = rows;
                filterAppointments(etStaffSearch.getText().toString().trim());
            }
            @Override public void onError(String message) {
                Toast.makeText(StaffAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void filterAppointments(String query) {
        displayList.clear();
        for (Appointment a : fullAppointmentList) {
            boolean match = query.isEmpty() ||
                    (a.getPatientName() != null && a.getPatientName().toLowerCase().contains(query.toLowerCase())) ||
                    (a.getPatientPhone() != null && a.getPatientPhone().contains(query)) ||
                    (a.getAppointmentCode() != null && a.getAppointmentCode().toLowerCase().contains(query.toLowerCase()));
            if (match) {
                displayList.add(a);
            }
        }

        tvStaffTotalCount.setText("Tổng số: " + displayList.size() + " ca");
        if (displayList.isEmpty()) {
            rvStaffAppointments.setVisibility(View.GONE);
            tvStaffEmptyState.setVisibility(View.VISIBLE);
        } else {
            rvStaffAppointments.setVisibility(View.VISIBLE);
            tvStaffEmptyState.setVisibility(View.GONE);

            adapter = new AppointmentAdapter(this, displayList, accountant ? User.ROLE_ACCOUNTANT : User.ROLE_STAFF, new AppointmentAdapter.OnAppointmentActionListener() {
                @Override
                public void onPrimaryAction(Appointment appointment) {
                    showAppointment(appointment);
                }

                @Override
                public void onSecondaryAction(Appointment appointment) {
                    showCancelDialog(appointment);
                }

                @Override
                public void onItemClick(Appointment appointment) {
                    showAppointment(appointment);
                }
            });
            rvStaffAppointments.setAdapter(adapter);
        }
    }

    private void showFollowUps() {
        TcpClient.sendRequest("FOLLOW_UP_LIST", null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                org.json.JSONArray plans = response.optJSONArray("data");
                if (plans == null || plans.length() == 0) {
                    Toast.makeText(StaffAppointmentsActivity.this, "Chưa có kế hoạch tái khám.", Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] labels = new String[plans.length()];
                for (int i = 0; i < labels.length; i++) {
                    org.json.JSONObject plan = plans.optJSONObject(i);
                    labels[i] = plan.optString("patientName") + " · " + plan.optString("dueDate")
                            + ("BOOKED".equals(plan.optString("status")) ? " · Đã đặt" : "");
                }
                new AlertDialog.Builder(StaffAppointmentsActivity.this).setTitle("Kế hoạch tái khám")
                        .setItems(labels, (dialog, which) -> showFollowUp(plans.optJSONObject(which)))
                        .setNegativeButton("Đóng", null).show();
            }

            @Override public void onError(String message) {
                Toast.makeText(StaffAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showFollowUp(org.json.JSONObject plan) {
        EditText note = new EditText(this);
        note.setHint("Nội dung liên hệ và tình trạng bệnh nhân tự báo");
        note.setText(plan.optString("contactNote"));
        AlertDialog.Builder details = new AlertDialog.Builder(this).setTitle(plan.optString("patientName"))
                .setMessage("SĐT: " + plan.optString("patientPhone") + "\nNgày tái khám: " + plan.optString("dueDate"))
                .setView(note).setNegativeButton("Đóng", null)
                .setPositiveButton("Lưu liên hệ", (dialog, which) -> {
                    org.json.JSONObject data = new org.json.JSONObject();
                    try {
                        data.put("planId", plan.optInt("id"));
                        data.put("note", note.getText().toString());
                    } catch (org.json.JSONException e) {
                        return;
                    }
                    TcpClient.sendRequest("FOLLOW_UP_CONTACT", data, new TcpClient.ResponseCallback() {
                        @Override public void onSuccess(org.json.JSONObject response) { showFollowUps(); }
                        @Override public void onError(String message) {
                            Toast.makeText(StaffAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                    });
                });
        if (!"BOOKED".equals(plan.optString("status"))) {
            details.setNeutralButton("Đặt lịch", (dialog, which) -> {
                Intent booking = new Intent(this, com.phongkham.app.activities.patient.BookAppointmentActivity.class);
                booking.putExtra("followUpPlanId", plan.optInt("id"));
                booking.putExtra("followUpPatientId", plan.optInt("patientId"));
                booking.putExtra("selectedDoctorId", plan.optInt("doctorId"));
                startActivity(booking);
            });
        }
        details.show();
    }

    private void showHandover() {
        TcpClient.sendRequest("HANDOVER_GET", null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                if (isFinishing()) return;
                org.json.JSONObject handover = response.optJSONObject("data");
                if (handover == null) return;
                StringBuilder summary = new StringBuilder();
                appendHandoverGroup(summary, "Đã kết thúc", handover.optJSONArray("completed"));
                appendHandoverGroup(summary, "Đang khám", handover.optJSONArray("inProgress"));
                appendHandoverGroup(summary, "Sắp khám / Đang chờ", handover.optJSONArray("waiting"));
                String status = handover.optString("status");
                AlertDialog.Builder dialog = new AlertDialog.Builder(StaffAppointmentsActivity.this)
                        .setTitle("Bàn giao ca ngày " + handover.optString("date"))
                        .setNegativeButton("Đóng", null);
                if ("DRAFT".equals(status)) {
                    EditText notes = new EditText(StaffAppointmentsActivity.this);
                    notes.setHint("Ghi tình trạng và việc cần tiếp tục");
                    dialog.setMessage(summary.toString()).setView(notes).setPositiveButton("Xác nhận giao", (d, button) ->
                            submitHandover("HANDOVER_CREATE", "notes", notes.getText().toString()));
                } else {
                    summary.append("\nGiao: ").append(handover.optString("outgoingName")).append("\n")
                            .append(handover.optString("notes"));
                    if ("ACCEPTED".equals(status)) summary.append("\nNhận: ").append(handover.optString("incomingName"));
                    dialog.setMessage(summary.toString());
                    if ("PENDING".equals(status) && handover.optInt("outgoingId") != session.getUserId()) {
                        dialog.setPositiveButton("Xác nhận nhận ca", (d, button) ->
                                submitHandover("HANDOVER_ACCEPT", "handoverId", handover.optInt("id")));
                    }
                }
                dialog.show();
            }

            @Override public void onError(String message) {
                Toast.makeText(StaffAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void appendHandoverGroup(StringBuilder summary, String label, org.json.JSONArray entries) {
        summary.append(label).append("\n");
        if (entries == null || entries.length() == 0) summary.append("Không có lịch\n");
        for (int i = 0; entries != null && i < entries.length(); i++) {
            org.json.JSONObject entry = entries.optJSONObject(i);
            summary.append(entry.optString("code")).append(" · ").append(entry.optString("time"));
            if (entry.optInt("queue") > 0) summary.append(" · STT ").append(entry.optInt("queue"));
            summary.append("\n");
        }
        summary.append("\n");
    }

    private void submitHandover(String action, String field, Object value) {
        org.json.JSONObject data = new org.json.JSONObject();
        try {
            data.put(field, value);
        } catch (org.json.JSONException e) {
            return;
        }
        TcpClient.sendRequest(action, data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) { showHandover(); }
            @Override public void onError(String message) {
                Toast.makeText(StaffAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void goBack() {
        if (accountant) {
            session.logout();
            startActivity(new Intent(this, com.phongkham.app.activities.AuthActivity.class));
        }
        finish();
    }

    @Override public void onBackPressed() { goBack(); }

    private void showAppointment(Appointment appointment) {
        if (accountant) {
            Intent invoice = new Intent(this, StaffInvoiceActivity.class);
            invoice.putExtra("appointment", appointment);
            startActivity(invoice);
            return;
        }
        AlertDialog.Builder details = new AlertDialog.Builder(this)
                .setTitle(appointment.getAppointmentCode())
                .setMessage(appointment.getPatientName() + " · " + appointment.getPatientPhone()
                        + "\n" + appointment.getAppointmentDate() + " · " + appointment.getTimeSlot()
                        + "\nSố thứ tự: " + appointment.getQueueNumber());
        if (canCheckIn(appointment)) {
            details.setPositiveButton("Tiếp nhận", (dialog, which) ->
                    submitAction("APPOINTMENT_CHECK_IN", appointment, null, null));
            details.setNeutralButton("Đổi lịch", (dialog, which) -> {
                Intent intent = new Intent(this, com.phongkham.app.activities.patient.BookAppointmentActivity.class);
                intent.putExtra("rescheduleAppointment", appointment);
                intent.putExtra("selectedDoctorId", appointment.getDoctorId());
                startActivity(intent);
            });
        }
        details.setNegativeButton("Đóng", null).show();
    }

    private boolean canCheckIn(Appointment appointment) {
        return appointment.getQueueNumber() == 0 && (Appointment.STATUS_BOOKED.equals(appointment.getStatus()));
    }

    private void showCancelDialog(Appointment appointment) {
        android.widget.EditText reason = new android.widget.EditText(this);
        reason.setHint("Lý do hủy lịch");
        new AlertDialog.Builder(this)
                .setTitle("Hủy lịch " + appointment.getAppointmentCode())
                .setView(reason)
                .setPositiveButton("Xác nhận", (dialog, which) ->
                        submitAction("APPOINTMENT_CANCEL", appointment, "reason", reason.getText().toString().trim()))
                .setNegativeButton("Quay lại", null)
                .show();
    }

    private void submitAction(String action, Appointment appointment, String field, String value) {
        ClinicApi.appointmentAction(action, appointment.getId(), field, value, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                int queue = response.optInt("queueNumber");
                Toast.makeText(StaffAppointmentsActivity.this,
                        queue > 0 ? "Đã tiếp nhận. Số thứ tự " + queue : "Đã hủy lịch.", Toast.LENGTH_SHORT).show();
                loadAppointments();
            }

            @Override public void onError(String message) {
                Toast.makeText(StaffAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadAppointments();
    }
}
