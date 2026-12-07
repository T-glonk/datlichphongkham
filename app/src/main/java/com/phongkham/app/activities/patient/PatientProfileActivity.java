package com.phongkham.app.activities.patient;

import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.phongkham.app.R;
import com.phongkham.app.network.TcpClient;

public class PatientProfileActivity extends AppCompatActivity {
    private ImageView ivBack;
    private EditText etProfileFullName, etProfilePhone, etProfileEmail, etProfileBirthDate, etProfileGender;
    private EditText etProfileInsurance, etProfileAddress, etProfileMedicalHistory, etProfileAllergies;
    private Button btnSaveProfile, btnNavChangePass, btnNavNotifications;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_patient_profile);


        initViews();
        loadUserProfile();
        setupListeners();
    }

    private void initViews() {
        ivBack = findViewById(R.id.ivBack);
        etProfileFullName = findViewById(R.id.etProfileFullName);
        etProfilePhone = findViewById(R.id.etProfilePhone);
        etProfileEmail = findViewById(R.id.etProfileEmail);
        etProfileBirthDate = findViewById(R.id.etProfileBirthDate);
        etProfileGender = findViewById(R.id.etProfileGender);
        etProfileInsurance = findViewById(R.id.etProfileInsurance);
        etProfileAddress = findViewById(R.id.etProfileAddress);
        etProfileMedicalHistory = findViewById(R.id.etProfileMedicalHistory);
        etProfileAllergies = findViewById(R.id.etProfileAllergies);
        etProfileFullName.setEnabled(false);
        etProfilePhone.setEnabled(false);
        etProfileEmail.setEnabled(false);
        etProfileBirthDate.setHint("YYYY-MM-DD");
        btnSaveProfile = findViewById(R.id.btnSaveProfile);
        btnNavChangePass = findViewById(R.id.btnNavChangePass);
        btnNavNotifications = findViewById(R.id.btnNavNotifications);
    }

    private void loadUserProfile() {
        btnSaveProfile.setEnabled(false);
        TcpClient.sendRequest("PATIENT_PROFILE_GET", null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                org.json.JSONObject profile = response.optJSONObject("data");
                if (profile == null || isFinishing()) return;
                etProfileFullName.setText(profile.optString("fullName"));
                etProfilePhone.setText(profile.optString("phone"));
                etProfileEmail.setText(profile.optString("email"));
                etProfileBirthDate.setText(profile.optString("birthDate"));
                etProfileGender.setText(profile.optString("gender"));
                etProfileInsurance.setText(profile.optString("insuranceNumber"));
                etProfileAddress.setText(profile.optString("address"));
                etProfileMedicalHistory.setText(profile.optString("medicalHistory"));
                etProfileAllergies.setText(profile.optString("allergies"));
                btnSaveProfile.setEnabled(true);
            }

            @Override public void onError(String message) {
                Toast.makeText(PatientProfileActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void setupListeners() {
        ivBack.setOnClickListener(v -> finish());
        btnSaveProfile.setOnClickListener(v -> handleSaveProfile());
        btnNavChangePass.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(this, com.phongkham.app.activities.ChangePasswordActivity.class);
            startActivity(intent);
        });
        btnNavNotifications.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(this, com.phongkham.app.activities.NotificationActivity.class);
            startActivity(intent);
        });
    }

    private void handleSaveProfile() {
        org.json.JSONObject data = new org.json.JSONObject();
        try {
            data.put("birthDate", etProfileBirthDate.getText().toString().trim());
            data.put("gender", etProfileGender.getText().toString().trim());
            data.put("insuranceNumber", etProfileInsurance.getText().toString().trim());
            data.put("address", etProfileAddress.getText().toString().trim());
            data.put("medicalHistory", etProfileMedicalHistory.getText().toString().trim());
            data.put("allergies", etProfileAllergies.getText().toString().trim());
        } catch (org.json.JSONException e) {
            Toast.makeText(this, "Không thể gửi hồ sơ.", Toast.LENGTH_SHORT).show();
            return;
        }

        btnSaveProfile.setEnabled(false);
        TcpClient.sendRequest("PATIENT_PROFILE_UPDATE", data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(org.json.JSONObject response) {
                Toast.makeText(PatientProfileActivity.this, "Đã cập nhật hồ sơ.", Toast.LENGTH_SHORT).show();
                finish();
            }

            @Override public void onError(String message) {
                btnSaveProfile.setEnabled(true);
                Toast.makeText(PatientProfileActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
