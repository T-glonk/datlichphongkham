package com.phongkham.app.activities.patient;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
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

import java.util.ArrayList;
import java.util.List;

public class PatientAppointmentsActivity extends AppCompatActivity {

    private ImageView ivBack;
    private TextView tvEmptyState;
    private RecyclerView rvPatientAppointments;
    private AppointmentAdapter adapter;
    private List<Appointment> appointmentList = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_patient_appointments);


        initViews();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        tvEmptyState = findViewById(R.id.tvEmptyState);
        rvPatientAppointments = findViewById(R.id.rvPatientAppointments);

        ivBack.setOnClickListener(v -> finish());
        findViewById(R.id.btnPatientNotifications).setOnClickListener(v ->
                startActivity(new Intent(this, com.phongkham.app.activities.NotificationActivity.class)));
        rvPatientAppointments.setLayoutManager(new LinearLayoutManager(this));
    }

    private void loadAppointments() {
        ClinicApi.listAppointments("APPOINTMENT_LIST_OWN", null, new ClinicApi.ListCallback() {
            @Override public void onLoaded(List<Appointment> rows) {
                if (isFinishing()) return;
                appointmentList = rows;
                showAppointments();
            }
            @Override public void onError(String message) {
                Toast.makeText(PatientAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showAppointments() {

        if (appointmentList.isEmpty()) {
            tvEmptyState.setVisibility(View.VISIBLE);
            rvPatientAppointments.setVisibility(View.GONE);
        } else {
            tvEmptyState.setVisibility(View.GONE);
            rvPatientAppointments.setVisibility(View.VISIBLE);

            adapter = new AppointmentAdapter(this, appointmentList, User.ROLE_PATIENT, new AppointmentAdapter.OnAppointmentActionListener() {
                @Override
                public void onPrimaryAction(Appointment appointment) {
                    // Xem kết quả khám / đơn thuốc nếu COMPLETED
                    if (Appointment.STATUS_COMPLETED.equals(appointment.getStatus())) {
                        Intent intent = new Intent(PatientAppointmentsActivity.this, MedicalRecordDetailActivity.class);
                        intent.putExtra("appointment", appointment);
                        startActivity(intent);
                    } else {
                        showAppointmentDetailDialog(appointment);
                    }
                }

                @Override
                public void onSecondaryAction(Appointment appointment) {
                    if (Appointment.STATUS_COMPLETED.equals(appointment.getStatus())) {
                        showAppointmentDetailDialog(appointment);
                    } else {
                        // Hủy lịch
                        handleCancelAppointment(appointment);
                    }
                }

                @Override
                public void onItemClick(Appointment appointment) {
                    showAppointmentDetailDialog(appointment);
                }
            });
            rvPatientAppointments.setAdapter(adapter);
        }
    }

    private void handleCancelAppointment(Appointment appointment) {
        android.widget.EditText reason = new android.widget.EditText(this);
        reason.setHint("Lý do hủy lịch");
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Hủy lịch " + appointment.getAppointmentCode())
                .setView(reason)
                .setPositiveButton("Hủy lịch này", null)
                .setNegativeButton("Giữ lại lịch", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            android.widget.Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            confirm.setOnClickListener(button -> {
                String reasonText = reason.getText().toString().trim();
                if (reasonText.isEmpty()) {
                    reason.setError("Vui lòng nhập lý do hủy.");
                    return;
                }
                confirm.setEnabled(false);
                ClinicApi.appointmentAction("APPOINTMENT_CANCEL", appointment.getId(), "reason", reasonText,
                        new TcpClient.ResponseCallback() {
                    @Override public void onSuccess(org.json.JSONObject response) {
                        dialog.dismiss();
                        loadAppointments();
                    }

                    @Override public void onError(String message) {
                        confirm.setEnabled(true);
                        reason.setError(message);
                    }
                });
            });
        });
        dialog.show();
    }

    private void openReschedule(Appointment appointment) {
        Intent intent = new Intent(this, BookAppointmentActivity.class);
        intent.putExtra("rescheduleAppointment", appointment);
        intent.putExtra("selectedDoctorId", appointment.getDoctorId());
        startActivity(intent);
    }

    private void showReferral(Appointment visit) {
        ClinicApi.appointmentAction("REFERRAL_GET", visit.getId(), null, null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                org.json.JSONObject referral = response.optJSONObject("data");
                if (referral == null || isFinishing()) return;
                String text = "Phòng khám Lê Lợi\nMã lần khám " + referral.optString("appointmentCode")
                        + "\nBệnh nhân " + referral.optString("patientName")
                        + "\nNơi tiếp nhận " + referral.optString("destination")
                        + ("URGENT".equals(referral.optString("urgency")) ? "\nMức độ Khẩn cấp"
                            : ("OUTSIDE_CAPACITY".equals(referral.optString("urgency")) ? "\nMức độ Vượt khả năng thực hiện" : ""))
                        + "\nLý do " + referral.optString("reason")
                        + "\nThời điểm " + referral.optString("createdAt");
                new AlertDialog.Builder(PatientAppointmentsActivity.this).setTitle("Phiếu chuyển viện")
                        .setMessage(text).setPositiveButton("In hoặc lưu PDF", (dialog, which) -> printReferral(text))
                        .setNegativeButton("Đóng", null).show();
            }

            @Override public void onError(String message) {
                Toast.makeText(PatientAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void printReferral(String text) {
        android.webkit.WebView document = new android.webkit.WebView(this);
        document.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public void onPageFinished(android.webkit.WebView view, String url) {
                android.print.PrintManager manager = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
                if (manager != null) manager.print("Phiếu chuyển viện", view.createPrintDocumentAdapter("Phiếu chuyển viện"), null);
            }
        });
        document.loadDataWithBaseURL(null, "<html><meta charset='utf-8'><body style='white-space:pre-line'>"
                + android.text.TextUtils.htmlEncode(text) + "</body></html>", "text/html", "UTF-8", null);
    }

    private void showAppointmentDetailDialog(Appointment appt) {
        if ("REFERRED".equals(appt.getStatus())) {
            showReferral(appt);
            return;
        }
        AlertDialog.Builder details = new AlertDialog.Builder(this)
                .setTitle("Chi tiết lịch hẹn: " + appt.getAppointmentCode())
                .setMessage("• Bác sĩ: " + appt.getDoctorName() + " (" + appt.getSpecialtyName() + ")\n" +
                        "• Ngày khám: " + appt.getAppointmentDate() + "\n" +
                        "• Khung giờ: " + appt.getTimeSlot() + "\n" +
                        "• Trạng thái: " + appt.getStatus() + "\n" +
                        "• Số thứ tự tiếp nhận: #" + (appt.getQueueNumber() > 0 ? appt.getQueueNumber() : "Chưa cấp") + "\n" +
                        "• Triệu chứng: " + appt.getSymptoms() + "\n" +
                        "• Thời gian đặt: " + appt.getCreatedAt())
                .setPositiveButton("Đóng", null);
        if (Appointment.STATUS_BOOKED.equals(appt.getStatus())) {
            details.setNeutralButton("Đổi lịch", (dialog, which) -> openReschedule(appt));
        }
        details.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadAppointments();
    }
}
