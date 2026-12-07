package com.phongkham.app.activities.patient;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.phongkham.app.R;
import com.phongkham.app.activities.AuthActivity;
import com.phongkham.app.adapters.DoctorAdapter;
import com.phongkham.app.adapters.SpecialtyAdapter;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.models.Doctor;
import com.phongkham.app.models.Specialty;
import com.phongkham.app.utils.SessionManager;

import java.util.ArrayList;
import java.util.List;

public class PatientMainActivity extends AppCompatActivity {
    private SessionManager sessionManager;
    private final List<Doctor> availableDoctors = new ArrayList<>();

    private TextView tvWelcomePatient, tvResetFilter;
    private ImageView ivLogout;
    private EditText etSearchDoctor;
    private CardView cardBookAction, cardMyAppointments, cardMyProfile;
    private RecyclerView rvSpecialties, rvDoctors;

    private List<Doctor> doctorList = new ArrayList<>();
    private DoctorAdapter doctorAdapter;
    private Integer selectedSpecialtyId = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_patient_main);

        sessionManager = new SessionManager(this);

        initViews();
        setupData();
        setupListeners();
    }

    private void initViews() {
        tvWelcomePatient = findViewById(R.id.tvWelcomePatient);
        tvResetFilter = findViewById(R.id.tvResetFilter);
        ivLogout = findViewById(R.id.ivLogout);
        etSearchDoctor = findViewById(R.id.etSearchDoctor);
        cardBookAction = findViewById(R.id.cardBookAction);
        cardMyAppointments = findViewById(R.id.cardMyAppointments);
        cardMyProfile = findViewById(R.id.cardMyProfile);
        rvSpecialties = findViewById(R.id.rvSpecialties);
        rvDoctors = findViewById(R.id.rvDoctors);

        tvWelcomePatient.setText("Xin chào, " + sessionManager.getFullName());
    }

    private void setupData() {
        rvSpecialties.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        ClinicApi.listSpecialties(new ClinicApi.CatalogCallback<Specialty>() {
            @Override public void onLoaded(List<Specialty> entries) {
                if (isFinishing()) return;
                SpecialtyAdapter adapter = new SpecialtyAdapter(PatientMainActivity.this, entries, specialty -> {
                    selectedSpecialtyId = specialty.getId();
                    filterDoctors();
                });
                rvSpecialties.setAdapter(adapter);
            }
            @Override public void onError(String message) {
                Toast.makeText(PatientMainActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
        doctorAdapter = new DoctorAdapter(this, doctorList, new DoctorAdapter.OnDoctorClickListener() {
            @Override
            public void onDoctorClick(Doctor doctor) {
                Intent intent = new Intent(PatientMainActivity.this, DoctorDetailActivity.class);
                intent.putExtra("doctor", doctor);
                startActivity(intent);
            }

            @Override
            public void onBookClick(Doctor doctor) {
                Intent intent = new Intent(PatientMainActivity.this, BookAppointmentActivity.class);
                intent.putExtra("selectedDoctorId", doctor.getId());
                startActivity(intent);
            }
        });
        rvDoctors.setLayoutManager(new LinearLayoutManager(this));
        rvDoctors.setAdapter(doctorAdapter);
    }

    private void setupListeners() {
        cardBookAction.setOnClickListener(v -> startActivity(new Intent(this, BookAppointmentActivity.class)));
        cardMyAppointments.setOnClickListener(v -> startActivity(new Intent(this, PatientAppointmentsActivity.class)));
        cardMyProfile.setOnClickListener(v -> startActivity(new Intent(this, PatientProfileActivity.class)));

        tvResetFilter.setOnClickListener(v -> {
            selectedSpecialtyId = null;
            etSearchDoctor.setText("");
            filterDoctors();
        });

        etSearchDoctor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterDoctors();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        ivLogout.setOnClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle("Đăng xuất")
                    .setMessage("Bạn có chắc chắn muốn đăng xuất tài khoản?")
                    .setPositiveButton("Đăng xuất", (dialog, which) -> {
                        sessionManager.logout();
                        startActivity(new Intent(PatientMainActivity.this, AuthActivity.class));
                        finish();
                    })
                    .setNegativeButton("Hủy", null)
                    .show();
        });
    }

    private void filterDoctors() {
        String keyword = etSearchDoctor.getText().toString().trim();
        String normalized = keyword.toLowerCase(java.util.Locale.ROOT);
        doctorList.clear();
        for (Doctor doctor : availableDoctors) {
            if ((selectedSpecialtyId == null || selectedSpecialtyId == doctor.getSpecialtyId())
                    && (doctor.getFullName().toLowerCase(java.util.Locale.ROOT).contains(normalized)
                    || doctor.getSpecialtyName().toLowerCase(java.util.Locale.ROOT).contains(normalized))) doctorList.add(doctor);
        }
        doctorAdapter.notifyDataSetChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClinicApi.listDoctors(new ClinicApi.CatalogCallback<Doctor>() {
            @Override public void onLoaded(List<Doctor> entries) {
                if (isFinishing()) return;
                availableDoctors.clear();
                availableDoctors.addAll(entries);
                filterDoctors();
            }
            @Override public void onError(String message) {
                Toast.makeText(PatientMainActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
