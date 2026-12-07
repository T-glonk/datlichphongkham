package com.phongkham.app.activities.doctor;

import android.app.DatePickerDialog;
import android.content.Intent;
import android.os.Bundle;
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

public class DoctorAppointmentsActivity extends AppCompatActivity {

    private ImageView ivBack;
    private TextView tvAppointmentCount, tvDoctorEmptyState;
    private EditText etDoctorDateFilter;
    private RecyclerView rvDoctorAppointments;

    private String selectedDate = "";
    private List<Appointment> appointmentList = new ArrayList<>();
    private AppointmentAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_doctor_appointments);


        selectedDate = DateTimeUtils.getToday();

        initViews();
        setupDatePicker();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        tvAppointmentCount = findViewById(R.id.tvAppointmentCount);
        tvDoctorEmptyState = findViewById(R.id.tvDoctorEmptyState);
        etDoctorDateFilter = findViewById(R.id.etDoctorDateFilter);
        rvDoctorAppointments = findViewById(R.id.rvDoctorAppointments);

        ivBack.setOnClickListener(v -> finish());
        etDoctorDateFilter.setText(selectedDate);
        rvDoctorAppointments.setLayoutManager(new LinearLayoutManager(this));
    }

    private void setupDatePicker() {
        etDoctorDateFilter.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            DatePickerDialog dialog = new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
                Calendar cal = Calendar.getInstance();
                cal.set(year, month, dayOfMonth);
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
                selectedDate = sdf.format(cal.getTime());
                etDoctorDateFilter.setText(selectedDate);
                loadAppointments();
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
            dialog.show();
        });
    }

    private void loadAppointments() {
        String date = selectedDate;
        ClinicApi.listAppointments("GET_DOCTOR_APPOINTMENTS", date, new ClinicApi.ListCallback() {
            @Override public void onLoaded(List<Appointment> rows) {
                if (isFinishing() || !date.equals(selectedDate)) return;
                appointmentList = rows;
                showAppointments();
            }

            @Override public void onError(String message) {
                Toast.makeText(DoctorAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showAppointments() {

        if (appointmentList.isEmpty()) {
            rvDoctorAppointments.setVisibility(View.GONE);
            tvDoctorEmptyState.setVisibility(View.VISIBLE);
            tvAppointmentCount.setText("Danh sách ca khám ngày " + selectedDate + " (0 ca):");
        } else {
            rvDoctorAppointments.setVisibility(View.VISIBLE);
            tvDoctorEmptyState.setVisibility(View.GONE);
            tvAppointmentCount.setText("Danh sách ca khám ngày " + selectedDate + " (" + appointmentList.size() + " bệnh nhân):");

            adapter = new AppointmentAdapter(this, appointmentList, User.ROLE_DOCTOR, new AppointmentAdapter.OnAppointmentActionListener() {
                @Override
                public void onPrimaryAction(Appointment appointment) {
                    openAppointment(appointment);
                }

                @Override
                public void onSecondaryAction(Appointment appointment) {
                    if (Appointment.STATUS_ARRIVED.equals(appointment.getStatus())) {
                        new AlertDialog.Builder(DoctorAppointmentsActivity.this)
                                .setTitle("Xác nhận bệnh nhân vắng mặt")
                                .setPositiveButton("Báo vắng", (dialog, which) ->
                                        updateExamStatus(appointment, Appointment.STATUS_NO_SHOW, DoctorAppointmentsActivity.this::loadAppointments))
                                .setNegativeButton("Quay lại", null).show();
                    }
                }

                @Override
                public void onItemClick(Appointment appointment) {
                    openAppointment(appointment);
                }
            });
            rvDoctorAppointments.setAdapter(adapter);
        }
    }

    private void openAppointment(Appointment appointment) {
        String status = appointment.getStatus();
        if (Appointment.STATUS_COMPLETED.equals(status) || Appointment.STATUS_IN_PROGRESS.equals(status)) {
            showExam(appointment);
        } else if (Appointment.STATUS_ARRIVED.equals(status)) {
            updateExamStatus(appointment, Appointment.STATUS_IN_PROGRESS, () -> showExam(appointment));
        } else {
            Toast.makeText(this, "Lịch hẹn chưa sẵn sàng để khám.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showExam(Appointment appointment) {
        Intent intent = new Intent(this, DoctorExamineActivity.class);
        intent.putExtra("appointment", appointment);
        startActivity(intent);
    }

    private void updateExamStatus(Appointment appointment, String status, Runnable onSuccess) {
        ClinicApi.appointmentAction("APPOINTMENT_UPDATE_STATUS", appointment.getId(), "status", status,
                new TcpClient.ResponseCallback() {
                    @Override public void onSuccess(org.json.JSONObject response) { onSuccess.run(); }
                    @Override public void onError(String message) {
                        Toast.makeText(DoctorAppointmentsActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadAppointments();
    }
}
