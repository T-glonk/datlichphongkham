package com.phongkham.app.activities.staff;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.phongkham.app.R;
import com.phongkham.app.network.TcpClient;
import com.phongkham.app.models.Appointment;


public class NurseMeasureVitalsActivity extends AppCompatActivity {
    private ImageView ivBack;
    private TextView tvVitalsPatientInfo, tvVitalsDoctorInfo, tvAbnormalWarning;
    private EditText etHeight, etWeight, etTemperature, etBloodPressure, etHeartRate, etSpo2, etVitalsNotes;
    private Button btnSaveAndTransfer;

    private Appointment appointment;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nurse_measure_vitals);


        appointment = (Appointment) getIntent().getSerializableExtra("appointment");

        initViews();
        displayData();
        setupListeners();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        tvVitalsPatientInfo = findViewById(R.id.tvVitalsPatientInfo);
        tvVitalsDoctorInfo = findViewById(R.id.tvVitalsDoctorInfo);
        tvAbnormalWarning = findViewById(R.id.tvAbnormalWarning);
        etHeight = findViewById(R.id.etHeight);
        etWeight = findViewById(R.id.etWeight);
        etTemperature = findViewById(R.id.etTemperature);
        etBloodPressure = findViewById(R.id.etBloodPressure);
        etHeartRate = findViewById(R.id.etHeartRate);
        etSpo2 = findViewById(R.id.etSpo2);
        etVitalsNotes = findViewById(R.id.etVitalsNotes);
        btnSaveAndTransfer = findViewById(R.id.btnSaveAndTransfer);
    }

    private void displayData() {
        if (appointment == null) return;
        tvVitalsPatientInfo.setText("Bệnh nhân: " + appointment.getPatientName() + " (STT: #" + appointment.getQueueNumber() + ")");
        tvVitalsDoctorInfo.setText("Bác sĩ tiếp nhận: " + appointment.getDoctorName() + " • Phòng: " + appointment.getRoomCode());

    }

    private void checkWarningAlerts() {
        double temp = parseDouble(etTemperature.getText().toString());
        int heart = parseInt(etHeartRate.getText().toString());
        int spo2 = parseInt(etSpo2.getText().toString());

        StringBuilder sb = new StringBuilder();
        if (temp >= 38.0) sb.append("• Sốt cao (≥ 38.0°C)\n");
        if (spo2 > 0 && spo2 < 95) sb.append("• SpO₂ thấp (< 95%)\n");
        if (heart > 100) sb.append("• Nhịp tim nhanh (> 100 bpm)\n");
        else if (heart > 0 && heart < 60) sb.append("• Nhịp tim chậm (< 60 bpm)\n");

        if (sb.length() > 0) {
            tvAbnormalWarning.setVisibility(View.VISIBLE);
            tvAbnormalWarning.setText("⚠️ CẢNH BÁO CHỈ SỐ BẤT THƯỜNG:\n" + sb.toString().trim());
        } else {
            tvAbnormalWarning.setVisibility(View.GONE);
        }
    }

    private void setupListeners() {
        ivBack.setOnClickListener(v -> finish());

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                checkWarningAlerts();
            }
            @Override
            public void afterTextChanged(Editable s) {}
        };

        etTemperature.addTextChangedListener(watcher);
        etHeartRate.addTextChangedListener(watcher);
        etSpo2.addTextChangedListener(watcher);

        btnSaveAndTransfer.setOnClickListener(v -> handleSaveAndTransfer());
    }

    private void handleSaveAndTransfer() {
        if (appointment == null) return;

        double height = parseDouble(etHeight.getText().toString());
        double weight = parseDouble(etWeight.getText().toString());
        double temp = parseDouble(etTemperature.getText().toString());
        String bp = etBloodPressure.getText().toString().trim();
        int heart = parseInt(etHeartRate.getText().toString());
        int spo2 = parseInt(etSpo2.getText().toString());
        String notes = etVitalsNotes.getText().toString().trim();

        if (height <= 0 || weight <= 0 || temp <= 0 || bp.isEmpty() || heart <= 0 || spo2 <= 0) {
            Toast.makeText(this, "Vui lòng nhập đầy đủ các chỉ số sinh hiệu bắt buộc!", Toast.LENGTH_SHORT).show();
            return;
        }

        org.json.JSONObject data = new org.json.JSONObject();
        try {
            data.put("appointmentId", appointment.getId());
            data.put("height", height);
            data.put("weight", weight);
            data.put("temperature", temp);
            data.put("bloodPressure", bp);
            data.put("heartRate", heart);
            data.put("spo2", spo2);
            data.put("notes", notes);
        } catch (org.json.JSONException e) {
            Toast.makeText(this, "Kiểm tra định dạng chỉ số sinh tồn.", Toast.LENGTH_SHORT).show();
            return;
        }
        btnSaveAndTransfer.setEnabled(false);
        TcpClient.sendRequest("CLINICAL_SAVE_VITALS", data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                Toast.makeText(NurseMeasureVitalsActivity.this, "Đã lưu và chuyển bác sĩ.", Toast.LENGTH_LONG).show();
                finish();
            }

            @Override public void onError(String message) {
                btnSaveAndTransfer.setEnabled(true);
                Toast.makeText(NurseMeasureVitalsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private double parseDouble(String str) {
        try { return Double.parseDouble(str.trim()); } catch (Exception e) { return 0; }
    }

    private int parseInt(String str) {
        try { return Integer.parseInt(str.trim()); } catch (Exception e) { return 0; }
    }
}
