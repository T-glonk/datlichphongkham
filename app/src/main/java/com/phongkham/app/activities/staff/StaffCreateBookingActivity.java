package com.phongkham.app.activities.staff;

import android.app.DatePickerDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.phongkham.app.R;
import com.phongkham.app.network.TcpClient;
import org.json.JSONObject;
import com.phongkham.app.adapters.TimeSlotAdapter;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.models.Doctor;
import com.phongkham.app.models.TimeSlot;
import com.phongkham.app.utils.DateTimeUtils;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class StaffCreateBookingActivity extends AppCompatActivity {
    private ImageView ivBack;
    private EditText etStaffPatientName, etStaffPatientPhone, etStaffSelectDate, etStaffSymptoms;
    private Spinner spinnerStaffDoctor;
    private RecyclerView rvStaffSlots;
    private Button btnStaffSubmitBooking;


    private List<Doctor> doctorList = new ArrayList<>();
    private int slotQuery;
    private JSONObject selectedProfile;
    private EditText patientBirthDate;
    private android.widget.CheckBox sharedPhoneVerified;
    private TimeSlotAdapter slotAdapter;
    private Doctor selectedDoctor;
    private String selectedDate = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_staff_create_booking);


        selectedDate = DateTimeUtils.getToday();

        initViews();
        setupDoctors();
        setupDatePicker();
        setupListeners();
    }

    private Spinner spinnerClinicService;
    private List<JSONObject> consultationServices = new ArrayList<>();

    private void initViews() {
        spinnerClinicService = findViewById(R.id.spinnerClinicService);
        ivBack = findViewById(R.id.ivBack);
        etStaffPatientName = findViewById(R.id.etStaffPatientName);
        etStaffPatientPhone = findViewById(R.id.etStaffPatientPhone);
        patientBirthDate = findViewById(R.id.etStaffPatientBirthDate);
        sharedPhoneVerified = findViewById(R.id.cbSharedPhoneVerified);
        etStaffSelectDate = findViewById(R.id.etStaffSelectDate);
        etStaffSymptoms = findViewById(R.id.etStaffSymptoms);
        spinnerStaffDoctor = findViewById(R.id.spinnerStaffDoctor);
        rvStaffSlots = findViewById(R.id.rvStaffSlots);
        btnStaffSubmitBooking = findViewById(R.id.btnStaffSubmitBooking);

        etStaffSelectDate.setText(selectedDate);
        findViewById(R.id.btnLookupPatient).setOnClickListener(v -> lookupPatient());
        rvStaffSlots.setLayoutManager(new GridLayoutManager(this, 2));
    }

    private void lookupPatient() {
        android.widget.LinearLayout fields = new android.widget.LinearLayout(this);
        fields.setOrientation(android.widget.LinearLayout.VERTICAL);
        EditText phone = new EditText(this);
        phone.setHint("Số điện thoại");
        phone.setText(etStaffPatientPhone.getText().toString());
        EditText code = new EditText(this);
        code.setHint("Mã bệnh nhân");
        EditText name = new EditText(this);
        name.setHint("Họ tên");
        name.setText(etStaffPatientName.getText().toString());
        EditText birth = new EditText(this);
        birth.setHint("Ngày sinh YYYY-MM-DD");
        birth.setText(patientBirthDate.getText().toString());
        for (EditText field : new EditText[]{phone, code, name, birth}) fields.addView(field);
        new AlertDialog.Builder(this).setTitle("Tra cứu hồ sơ bệnh nhân").setView(fields)
                .setPositiveButton("Tìm", (dialog, which) -> {
                    JSONObject data = new JSONObject();
                    try {
                        data.put("phone", phone.getText().toString());
                        data.put("patientCode", code.getText().toString());
                        data.put("fullName", name.getText().toString());
                        data.put("birthDate", birth.getText().toString());
                    } catch (org.json.JSONException e) {
                        return;
                    }
                    TcpClient.sendRequest("PATIENT_LOOKUP", data, new TcpClient.ResponseCallback() {
                        @Override public void onSuccess(JSONObject response) {
                            showProfiles(response.optJSONArray("data"));
                        }
                        @Override public void onError(String message) { showError(message); }
                    });
                }).setNegativeButton("Hủy", null).show();
    }

    private void showProfiles(org.json.JSONArray rows) {
        if (rows == null || rows.length() == 0) {
            showError("Chưa tìm thấy hồ sơ. Có thể tiếp tục tạo hồ sơ vãng lai.");
            return;
        }
        String[] names = new String[rows.length()];
        for (int i = 0; i < names.length; i++) {
            JSONObject row = rows.optJSONObject(i);
            names[i] = row.optString("patientCode") + " · " + row.optString("fullName") + "\n"
                    + row.optString("phone") + " · " + row.optString("birthDate");
        }
        new AlertDialog.Builder(this).setTitle("Xác minh hồ sơ với bệnh nhân")
                .setItems(names, (dialog, which) -> {
                    selectedProfile = rows.optJSONObject(which);
                    etStaffPatientName.setText(selectedProfile.optString("fullName"));
                    etStaffPatientPhone.setText(selectedProfile.optString("phone"));
                    patientBirthDate.setText(selectedProfile.optString("birthDate"));
                    sharedPhoneVerified.setChecked(false);
                    if (!selectedProfile.optBoolean("hasAccount")) showError("Có thể đề nghị bệnh nhân đăng ký bằng OTP.");
                }).setNegativeButton("Đóng", null).show();
    }

    private void setupDoctors() {
        ClinicApi.listDoctors(new ClinicApi.CatalogCallback<Doctor>() {
            @Override public void onLoaded(List<Doctor> entries) {
                if (isFinishing()) return;
                doctorList = entries;
                showDoctors();
            }
            @Override public void onError(String message) {
                Toast.makeText(StaffCreateBookingActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showDoctors() {
        List<String> docNames = new ArrayList<>();
        for (Doctor d : doctorList) {
            docNames.add(d.getFullName() + " (" + d.getSpecialtyName() + ")");
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, docNames);
        spinnerStaffDoctor.setAdapter(adapter);

        spinnerStaffDoctor.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position < doctorList.size()) {
                    selectedDoctor = doctorList.get(position);
                    loadConsultationServices(selectedDoctor);
                    loadTimeSlots();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void setupDatePicker() {
        etStaffSelectDate.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            DatePickerDialog dialog = new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
                Calendar cal = Calendar.getInstance();
                cal.set(year, month, dayOfMonth);
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
                selectedDate = sdf.format(cal.getTime());
                etStaffSelectDate.setText(selectedDate);
                loadTimeSlots();
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
            dialog.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
            dialog.show();
        });
    }

    private void loadConsultationServices(Doctor selected) {
        consultationServices.clear();
        spinnerClinicService.setAdapter(null);
        ClinicApi.consultationServices(selected.getSpecialtyId(), new ClinicApi.CatalogCallback<JSONObject>() {
            @Override public void onLoaded(List<JSONObject> entries) {
                if (isFinishing() || selectedDoctor == null || selected.getId() != selectedDoctor.getId()) return;
                consultationServices = entries;
                List<String> names = new ArrayList<>();
                for (JSONObject item : entries) {
                    names.add(item.optString("name") + " · " + DateTimeUtils.formatCurrency(item.optLong("fee")));
                }
                spinnerClinicService.setAdapter(new ArrayAdapter<>(StaffCreateBookingActivity.this,
                        android.R.layout.simple_spinner_dropdown_item, names));
            }
            @Override public void onError(String message) { showError(message); }
        });
    }

    private void loadTimeSlots() {
        int selection = ++slotQuery;
        slotAdapter = null;
        rvStaffSlots.setAdapter(null);
        btnStaffSubmitBooking.setEnabled(false);
        if (selectedDoctor == null) return;

        int doctorId = selectedDoctor.getId();
        String date = selectedDate;
        JSONObject data = new JSONObject();
        try {
            data.put("doctorId", doctorId);
            data.put("date", date);
        } catch (org.json.JSONException e) {
            showError("Không thể gửi ngày khám.");
            return;
        }
        TcpClient.sendRequest("GET_AVAILABLE_SLOTS", data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                if (selection != slotQuery || isFinishing()) return;
                List<TimeSlot> available = new ArrayList<>();
                org.json.JSONArray rows = response.optJSONArray("data");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null || !row.optBoolean("isAvailable")) continue;
                    available.add(new TimeSlot(row.optInt("id"), doctorId, row.optInt("assignmentId"), date, row.optString("slotTime"),
                            row.optInt("maxPatients"), row.optInt("bookedPatients")));
                }
                slotAdapter = new TimeSlotAdapter(StaffCreateBookingActivity.this, available,
                        slot -> btnStaffSubmitBooking.setEnabled(true));
                rvStaffSlots.setAdapter(slotAdapter);
                if (available.isEmpty()) showError("Bác sĩ không có khung giờ còn chỗ trong ngày này.");
            }
            @Override public void onError(String message) {
                if (selection == slotQuery) showError(message);
            }
        });
    }

    private void setupListeners() {
        ivBack.setOnClickListener(v -> finish());
        btnStaffSubmitBooking.setOnClickListener(v -> handleCreateBooking());
    }

    private void handleCreateBooking() {
        String patientName = etStaffPatientName.getText().toString().trim();
        String patientPhone = etStaffPatientPhone.getText().toString().trim();
        String birthDate = patientBirthDate.getText().toString().trim();
        String symptoms = etStaffSymptoms.getText().toString().trim();

        if (patientName.isEmpty() || patientPhone.isEmpty()) {
            Toast.makeText(this, "Vui lòng nhập họ tên và số điện thoại bệnh nhân!", Toast.LENGTH_SHORT).show();
            return;
        }

        TimeSlot selectedSlot = slotAdapter != null ? slotAdapter.getSelectedSlot() : null;
        if (selectedSlot == null) {
            Toast.makeText(this, "Vui lòng chọn khung giờ khám còn trống!", Toast.LENGTH_SHORT).show();
            return;
        }

        if (selectedDoctor == null) return;

        int serviceIndex = spinnerClinicService.getSelectedItemPosition();
        if (serviceIndex < 0 || serviceIndex >= consultationServices.size()) {
            showError("Chọn dịch vụ khám phù hợp.");
            return;
        }
        JSONObject data = new JSONObject();
        try {
            data.put("patientName", patientName);
            data.put("patientPhone", patientPhone);
            data.put("patientBirthDate", birthDate);
            data.put("sharedPhoneVerified", sharedPhoneVerified.isChecked());
            if (selectedProfile != null && selectedProfile.optString("phone").equals(patientPhone)
                    && selectedProfile.optString("fullName").equals(patientName)
                    && selectedProfile.optString("birthDate").equals(birthDate)) {
                data.put("patientId", selectedProfile.optInt("id"));
            }
            data.put("doctorId", selectedDoctor.getId());
            if (selectedSlot.getAssignmentId() > 0) data.put("assignmentId", selectedSlot.getAssignmentId());
            data.put("serviceId", consultationServices.get(serviceIndex).optInt("id"));
            data.put("specialtyId", selectedDoctor.getSpecialtyId());
            data.put("appointmentDate", selectedDate);
            data.put("timeSlot", selectedSlot.getSlotTime());
            data.put("symptoms", symptoms.isEmpty() ? "Đặt lịch tại quầy" : symptoms);
            data.put("appointmentType", "Đặt lịch tại quầy");
        } catch (org.json.JSONException e) {
            showError("Không thể gửi lịch hẹn.");
            return;
        }
        btnStaffSubmitBooking.setEnabled(false);
        TcpClient.sendRequest("APPOINTMENT_CREATE", data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                new AlertDialog.Builder(StaffCreateBookingActivity.this)
                        .setTitle("Đã tạo lịch hẹn")
                        .setMessage("Mã lịch hẹn: " + response.optString("appointmentCode"))
                        .setPositiveButton("Hoàn tất", (dialog, which) -> finish())
                        .show();
            }

            @Override public void onError(String message) {
                showError(message);
                loadTimeSlots();
            }
        });
    }

    private void showError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
