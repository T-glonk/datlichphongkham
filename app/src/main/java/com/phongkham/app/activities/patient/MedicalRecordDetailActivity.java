package com.phongkham.app.activities.patient;

import android.os.Bundle;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.phongkham.app.R;
import com.phongkham.app.adapters.PrescriptionAdapter;
import com.phongkham.app.models.Appointment;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.network.TcpClient;

import java.util.ArrayList;

public class MedicalRecordDetailActivity extends AppCompatActivity {
    private ImageView ivBack;
    private TextView tvRecordCode, tvRecordDoctor, tvRecordDate, tvSymptomsDetail, tvDiagnosisDetail, tvTestsDetail, tvDoctorNotes, tvFollowUpDate;
    private RecyclerView rvPrescription;

    private Appointment appointment;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_medical_record_detail);

        appointment = (Appointment) getIntent().getSerializableExtra("appointment");

        initViews();
        loadMedicalRecord();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        tvRecordCode = findViewById(R.id.tvRecordCode);
        tvRecordDoctor = findViewById(R.id.tvRecordDoctor);
        tvRecordDate = findViewById(R.id.tvRecordDate);
        tvSymptomsDetail = findViewById(R.id.tvSymptomsDetail);
        tvDiagnosisDetail = findViewById(R.id.tvDiagnosisDetail);
        tvTestsDetail = findViewById(R.id.tvTestsDetail);
        tvDoctorNotes = findViewById(R.id.tvDoctorNotes);
        tvFollowUpDate = findViewById(R.id.tvFollowUpDate);
        rvPrescription = findViewById(R.id.rvPrescription);

        ivBack.setOnClickListener(v -> finish());
        rvPrescription.setLayoutManager(new LinearLayoutManager(this));
    }

    private void loadMedicalRecord() {
        if (appointment == null) return;

        tvRecordCode.setText("Mã khám: " + appointment.getAppointmentCode());
        tvRecordDoctor.setText("Bác sĩ khám: " + appointment.getDoctorName() + " (" + appointment.getSpecialtyName() + ")");
        tvRecordDate.setText("Ngày khám: " + appointment.getAppointmentDate() + " (" + appointment.getTimeSlot() + ")");

        rvPrescription.setAdapter(new PrescriptionAdapter(this, new ArrayList<>()));
        tvSymptomsDetail.setText("Triệu chứng: " + appointment.getSymptoms());
        ClinicApi.appointmentAction("GET_MEDICAL_RECORD", appointment.getId(), null, null,
                new TcpClient.ResponseCallback() {
                    @Override
                    public void onSuccess(org.json.JSONObject response) {
                        org.json.JSONObject record = response.optJSONObject("data");
                        if (record == null || isFinishing()) return;
                        tvSymptomsDetail.setText("Triệu chứng: " + record.optString("symptoms", appointment.getSymptoms()));
                        tvDiagnosisDetail.setText("Chẩn đoán: " + record.optString("diagnosis"));
                        tvTestsDetail.setText("Chỉ định: " + record.optString("tests"));
                        tvDoctorNotes.setText("Lời dặn bác sĩ: " + record.optString("notes"));
                        tvFollowUpDate.setText("Tái khám: " + record.optString("followUpDate"));
                        rvPrescription.setAdapter(new PrescriptionAdapter(MedicalRecordDetailActivity.this,
                                ClinicApi.readPrescription(record.optJSONArray("prescription"))));
                    }

                    @Override
                    public void onError(String message) {
                        tvDiagnosisDetail.setText(message);
                    }
                });
    }
}
