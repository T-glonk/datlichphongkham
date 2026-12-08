package com.phongkham.app.activities.staff;

import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.phongkham.app.R;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.adapters.AppointmentAdapter;
import com.phongkham.app.models.Appointment;
import com.phongkham.app.models.Doctor;
import com.phongkham.app.models.User;
import com.phongkham.app.utils.DateTimeUtils;

import java.util.ArrayList;
import java.util.List;

public class StaffQueueTodayActivity extends AppCompatActivity {

    private ImageView ivBack;
    private Spinner spinnerQueueDoctor;
    private TextView tvQueueCount, tvQueueEmptyState;
    private RecyclerView rvStaffQueue;

    private List<Doctor> doctorList = new ArrayList<>();
    private List<Appointment> queueList = new ArrayList<>();
    private AppointmentAdapter adapter;
    private Integer selectedDoctorId = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_staff_queue_today);


        initViews();
        setupDoctorSpinner();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        spinnerQueueDoctor = findViewById(R.id.spinnerQueueDoctor);
        tvQueueCount = findViewById(R.id.tvQueueCount);
        tvQueueEmptyState = findViewById(R.id.tvQueueEmptyState);
        rvStaffQueue = findViewById(R.id.rvStaffQueue);

        ivBack.setOnClickListener(v -> finish());
        rvStaffQueue.setLayoutManager(new LinearLayoutManager(this));
    }

    private void setupDoctorSpinner() {
        ClinicApi.listDoctors(new ClinicApi.CatalogCallback<Doctor>() {
            @Override public void onLoaded(List<Doctor> entries) {
                if (isFinishing()) return;
                doctorList = entries;
                showDoctors();
            }
            @Override public void onError(String message) {
                Toast.makeText(StaffQueueTodayActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showDoctors() {
        List<String> names = new ArrayList<>();
        names.add("--- Tất cả bác sĩ hôm nay ---");
        for (Doctor d : doctorList) {
            names.add(d.getFullName() + " (" + d.getSpecialtyName() + ")");
        }

        ArrayAdapter<String> spinAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names);
        spinnerQueueDoctor.setAdapter(spinAdapter);

        spinnerQueueDoctor.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    selectedDoctorId = null;
                } else {
                    selectedDoctorId = doctorList.get(position - 1).getId();
                }
                loadQueue();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void loadQueue() {
        String today = DateTimeUtils.getToday();
        ClinicApi.listAppointments("GET_ALL_APPOINTMENTS", today, new ClinicApi.ListCallback() {
            @Override public void onLoaded(List<Appointment> rows) {
                if (!isFinishing()) showQueue(rows);
            }
            @Override public void onError(String message) {
                Toast.makeText(StaffQueueTodayActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showQueue(List<Appointment> allToday) {

        queueList.clear();
        for (Appointment a : allToday) {
            // Chỉ lấy các bệnh nhân đã check-in hoặc đang trong quy trình khám
            boolean isCheckedIn = a.getQueueNumber() > 0 ||
                    Appointment.STATUS_ARRIVED.equals(a.getStatus()) ||
                    Appointment.STATUS_IN_PROGRESS.equals(a.getStatus());

            if (isCheckedIn) {
                if (selectedDoctorId == null || a.getDoctorId() == selectedDoctorId) {
                    queueList.add(a);
                }
            }
        }

        tvQueueCount.setText("Hàng chờ hôm nay: " + queueList.size() + " bệnh nhân");
        if (queueList.isEmpty()) {
            rvStaffQueue.setVisibility(View.GONE);
            tvQueueEmptyState.setVisibility(View.VISIBLE);
        } else {
            rvStaffQueue.setVisibility(View.VISIBLE);
            tvQueueEmptyState.setVisibility(View.GONE);

            adapter = new AppointmentAdapter(this, queueList, User.ROLE_STAFF, new AppointmentAdapter.OnAppointmentActionListener() {
                @Override
                public void onPrimaryAction(Appointment appointment) {
                    onItemClick(appointment);
                }

                @Override
                public void onSecondaryAction(Appointment appointment) {}

                @Override
                public void onItemClick(Appointment appointment) {
                    Toast.makeText(StaffQueueTodayActivity.this, "Bệnh nhân: " + appointment.getPatientName() + " - STT " + appointment.getQueueNumber(), Toast.LENGTH_SHORT).show();
                }
            });
            rvStaffQueue.setAdapter(adapter);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadQueue();
    }
}
