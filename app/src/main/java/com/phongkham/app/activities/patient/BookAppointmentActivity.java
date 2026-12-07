package com.phongkham.app.activities.patient;

import android.app.DatePickerDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.phongkham.app.R;
import com.phongkham.app.adapters.TimeSlotAdapter;
import com.phongkham.app.models.Doctor;
import com.phongkham.app.models.Appointment;
import com.phongkham.app.models.Specialty;
import com.phongkham.app.models.TimeSlot;
import com.phongkham.app.network.TcpClient;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.utils.DateTimeUtils;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class BookAppointmentActivity extends AppCompatActivity {

    private ImageView ivBack;
    private Spinner spinnerSpecialty, spinnerDoctor;
    private TextView tvDoctorSummary, tvDoctorWorkingDays;
    private EditText etSelectDate, etSymptoms;
    private RecyclerView rvTimeSlots;
    private Button btnConfirmBooking;

    private android.widget.RadioGroup rgAppointmentType;
    private android.widget.RadioButton rbFirstVisit, rbFollowUp;
    private android.widget.LinearLayout layoutFollowUpDetails;
    private Spinner spinnerOldRecords;
    private TextView tvOldRecordSummary;

    private List<Specialty> specialtyList = new ArrayList<>();
    private List<Doctor> doctorList = new ArrayList<>();
    private int doctorQuery;
    private int slotQuery;
    private TimeSlotAdapter slotAdapter;

    private Doctor currentSelectedDoctor = null;
    private String selectedDate = "";
    private int preSelectedDoctorId = -1;
    private Appointment rescheduleAppointment;
    private int staffPlanId;
    private int staffPatientId;
    private int selectedPlanId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_book_appointment);


        preSelectedDoctorId = getIntent().getIntExtra("selectedDoctorId", -1);

        rescheduleAppointment = (Appointment) getIntent().getSerializableExtra("rescheduleAppointment");
        staffPlanId = getIntent().getIntExtra("followUpPlanId", 0);
        staffPatientId = getIntent().getIntExtra("followUpPatientId", 0);
        initViews();
        if (staffPlanId > 0) {
            rgAppointmentType.setVisibility(View.GONE);
            btnConfirmBooking.setText("Đặt lịch tái khám");
        }
        if (rescheduleAppointment != null) {
            etSymptoms.setHint("Lý do đổi lịch");
            btnConfirmBooking.setText("Xác nhận đổi lịch");
            rgAppointmentType.setVisibility(View.GONE);
        }
        setupSpecialties();
        setupDatePicker();
        setupFollowUpModule();
        setupListeners();
    }

    private Spinner spinnerClinicService;
    private List<JSONObject> consultationServices = new ArrayList<>();

    private void initViews() {
        spinnerClinicService = findViewById(R.id.spinnerClinicService);
        ivBack = findViewById(R.id.ivBack);
        spinnerSpecialty = findViewById(R.id.spinnerSpecialty);
        spinnerDoctor = findViewById(R.id.spinnerDoctor);
        tvDoctorSummary = findViewById(R.id.tvDoctorSummary);
        tvDoctorWorkingDays = findViewById(R.id.tvDoctorWorkingDays);
        etSelectDate = findViewById(R.id.etSelectDate);
        etSymptoms = findViewById(R.id.etSymptoms);
        rvTimeSlots = findViewById(R.id.rvTimeSlots);
        btnConfirmBooking = findViewById(R.id.btnConfirmBooking);

        rgAppointmentType = findViewById(R.id.rgAppointmentType);
        rbFirstVisit = findViewById(R.id.rbFirstVisit);
        rbFollowUp = findViewById(R.id.rbFollowUp);
        layoutFollowUpDetails = findViewById(R.id.layoutFollowUpDetails);
        spinnerOldRecords = findViewById(R.id.spinnerOldRecords);
        tvOldRecordSummary = findViewById(R.id.tvOldRecordSummary);

        selectedDate = DateTimeUtils.getToday();
        etSelectDate.setText(selectedDate);

        rvTimeSlots.setLayoutManager(new GridLayoutManager(this, 2));
    }

    private void setupSpecialties() {
        TcpClient.sendRequest("GET_SPECIALTIES", null, new TcpClient.ResponseCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                org.json.JSONArray rows = response.optJSONArray("data");
                specialtyList = new ArrayList<>();
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    specialtyList.add(new Specialty(row.optInt("id"), row.optString("name"),
                            row.optString("description"), ""));
                }
                showSpecialtyOptions();
            }

            @Override public void onError(String message) { showNetworkMessage(message); }
        });
    }

    private void showSpecialtyOptions() {
        List<String> specialtyNames = new ArrayList<>();
        specialtyNames.add("--- Tất cả dịch vụ Cơ Xương Khớp ---");
        for (Specialty s : specialtyList) {
            specialtyNames.add(s.getName());
        }

        ArrayAdapter<String> specAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, specialtyNames);
        spinnerSpecialty.setAdapter(specAdapter);

        spinnerSpecialty.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    loadDoctors(null);
                } else {
                    Specialty selectedSpec = specialtyList.get(position - 1);
                    loadDoctors(selectedSpec.getId());
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void loadDoctors(Integer specialtyId) {
        int selection = ++doctorQuery;
        currentSelectedDoctor = null;
        loadTimeSlots();
        JSONObject filter = new JSONObject();
        try {
            filter.put("specialtyId", specialtyId == null ? 0 : specialtyId);
        } catch (org.json.JSONException e) {
            showNetworkMessage("Không thể gửi bộ lọc chuyên khoa.");
            return;
        }
        TcpClient.sendRequest("GET_DOCTORS", filter, new TcpClient.ResponseCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                if (selection != doctorQuery || isFinishing()) return;
                org.json.JSONArray rows = response.optJSONArray("data");
                doctorList = new ArrayList<>();
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    Doctor doctor = new Doctor(row.optInt("id"), row.optInt("userId"), row.optString("fullName"),
                            row.optInt("specialtyId"), row.optString("specialtyName"), row.optString("degree"),
                            row.optInt("experienceYears"), row.optDouble("consultationFee"),
                            (float) row.optDouble("rating"), row.optString("bio"));
                    doctor.setWorkingDays(row.optString("workingDays"));
                    doctorList.add(doctor);
                }
                showDoctorOptions();
            }

            @Override public void onError(String message) {
                if (selection == doctorQuery) showNetworkMessage(message);
            }
        });
    }

    private void showDoctorOptions() {
        List<String> doctorNames = new ArrayList<>();
        int selectIdx = 0;

        for (int i = 0; i < doctorList.size(); i++) {
            Doctor doc = doctorList.get(i);
            doctorNames.add(doc.getFullName() + " (" + doc.getSpecialtyName() + ")");
            if (doc.getId() == preSelectedDoctorId) {
                selectIdx = i;
            }
        }

        if (doctorNames.isEmpty()) {
            doctorNames.add("Không tìm thấy bác sĩ");
        }

        ArrayAdapter<String> docAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, doctorNames);
        spinnerDoctor.setAdapter(docAdapter);
        if (!doctorList.isEmpty()) {
            spinnerDoctor.setSelection(selectIdx);
        }

        spinnerDoctor.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position < doctorList.size()) {
                    currentSelectedDoctor = doctorList.get(position);
                    loadConsultationServices(currentSelectedDoctor);
                    updateDoctorInfoCard();
                    loadTimeSlots();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void updateDoctorInfoCard() {
        if (currentSelectedDoctor != null) {
            tvDoctorSummary.setText("Bác sĩ: " + currentSelectedDoctor.getFullName() + " • Phí khám: " + DateTimeUtils.formatCurrency(currentSelectedDoctor.getConsultationFee()));
            tvDoctorWorkingDays.setText("Lịch trực: " + currentSelectedDoctor.getWorkingDays() + " • " + currentSelectedDoctor.getBio());
        }
    }

    private void setupFollowUpModule() {
        rgAppointmentType.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbFollowUp) {
                layoutFollowUpDetails.setVisibility(View.VISIBLE);
                loadPatientOldRecords();
            } else {
                layoutFollowUpDetails.setVisibility(View.GONE);
                selectedPlanId = 0;
                tvOldRecordSummary.setVisibility(View.GONE);
            }
        });
    }

    private void loadPatientOldRecords() {
        TcpClient.sendRequest("FOLLOW_UP_LIST", null, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                if (!rbFollowUp.isChecked() || isFinishing()) return;
                org.json.JSONArray rows = response.optJSONArray("data");
                List<JSONObject> plans = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                labels.add("Chọn kế hoạch tái khám");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject plan = rows.optJSONObject(i);
                    if (plan == null || "BOOKED".equals(plan.optString("status"))) continue;
                    plans.add(plan);
                    labels.add("Hẹn tái khám ngày " + plan.optString("dueDate"));
                }
                tvOldRecordSummary.setVisibility(View.VISIBLE);
                tvOldRecordSummary.setText(plans.isEmpty() ? "Chưa có kế hoạch tái khám đang chờ đặt lịch."
                        : "Chọn kế hoạch do bác sĩ chỉ định.");
                spinnerOldRecords.setAdapter(new ArrayAdapter<>(BookAppointmentActivity.this,
                        android.R.layout.simple_spinner_dropdown_item, labels));
                spinnerOldRecords.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                        selectedPlanId = position == 0 ? 0 : plans.get(position - 1).optInt("id");
                    }
                    @Override public void onNothingSelected(AdapterView<?> parent) { selectedPlanId = 0; }
                });
            }
            @Override public void onError(String message) { showNetworkMessage(message); }
        });
    }

    private void setupDatePicker() {
        etSelectDate.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            int year = c.get(Calendar.YEAR);
            int month = c.get(Calendar.MONTH);
            int day = c.get(Calendar.DAY_OF_MONTH);

            DatePickerDialog dialog = new DatePickerDialog(this, (view, y, m, d) -> {
                Calendar selectedCal = Calendar.getInstance();
                selectedCal.set(y, m, d);
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
                selectedDate = sdf.format(selectedCal.getTime());
                etSelectDate.setText(selectedDate);
                loadTimeSlots();
            }, year, month, day);

            dialog.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
            dialog.show();
        });
    }

    private void loadConsultationServices(Doctor selected) {
        consultationServices.clear();
        spinnerClinicService.setAdapter(null);
        ClinicApi.consultationServices(selected.getSpecialtyId(), new ClinicApi.CatalogCallback<JSONObject>() {
            @Override public void onLoaded(List<JSONObject> entries) {
                if (isFinishing() || currentSelectedDoctor == null || selected.getId() != currentSelectedDoctor.getId()) return;
                consultationServices = entries;
                List<String> names = new ArrayList<>();
                for (JSONObject item : entries) {
                    names.add(item.optString("name") + " · " + DateTimeUtils.formatCurrency(item.optLong("fee")));
                }
                spinnerClinicService.setAdapter(new ArrayAdapter<>(BookAppointmentActivity.this,
                        android.R.layout.simple_spinner_dropdown_item, names));
            }
            @Override public void onError(String message) { showNetworkMessage(message); }
        });
    }

    private void loadTimeSlots() {
        int selection = ++slotQuery;
        btnConfirmBooking.setEnabled(false);
        slotAdapter = null;
        rvTimeSlots.setAdapter(null);
        if (currentSelectedDoctor == null) return;

        int doctorId = currentSelectedDoctor.getId();
        String date = selectedDate;
        JSONObject filter = new JSONObject();
        try {
            filter.put("doctorId", doctorId);
            filter.put("date", date);
        } catch (org.json.JSONException e) {
            showNetworkMessage("Không thể gửi ngày khám.");
            return;
        }
        TcpClient.sendRequest("GET_AVAILABLE_SLOTS", filter, new TcpClient.ResponseCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                if (selection != slotQuery || isFinishing()) return;
                org.json.JSONArray rows = response.optJSONArray("data");
                List<TimeSlot> available = new ArrayList<>();
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null || !row.optBoolean("isAvailable")) continue;
                    available.add(new TimeSlot(row.optInt("id"), doctorId, row.optInt("assignmentId"), date, row.optString("slotTime"),
                            row.optInt("maxPatients"), row.optInt("bookedPatients")));
                }
                slotAdapter = new TimeSlotAdapter(BookAppointmentActivity.this, available,
                        slot -> btnConfirmBooking.setEnabled(true));
                rvTimeSlots.setAdapter(slotAdapter);
                if (available.isEmpty()) showNetworkMessage("Bác sĩ không có khung giờ còn chỗ trong ngày này.");
            }

            @Override public void onError(String message) {
                if (selection == slotQuery) showNetworkMessage(message);
            }
        });
    }

    private void showNetworkMessage(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void setupListeners() {
        ivBack.setOnClickListener(v -> finish());
        btnConfirmBooking.setOnClickListener(v -> handleConfirmBooking());
    }

    private void handleConfirmBooking() {
        if (currentSelectedDoctor == null) {
            Toast.makeText(this, "Vui lòng chọn bác sĩ khám!", Toast.LENGTH_SHORT).show();
            return;
        }

        TimeSlot selectedSlot = slotAdapter != null ? slotAdapter.getSelectedSlot() : null;
        if (selectedSlot == null) {
            Toast.makeText(this, "Vui lòng chọn 1 khung giờ khám còn trống!", Toast.LENGTH_SHORT).show();
            return;
        }

        String symptoms = etSymptoms.getText().toString().trim();
        if (symptoms.isEmpty()) {
            Toast.makeText(this, "Vui lòng nhập triệu chứng hoặc lý do khám!", Toast.LENGTH_SHORT).show();
            return;
        }

        Doctor doctor = currentSelectedDoctor;
        String date = selectedDate;
        String slot = selectedSlot.getSlotTime();
        int serviceIndex = spinnerClinicService.getSelectedItemPosition();
        if (serviceIndex < 0 || serviceIndex >= consultationServices.size()) {
            showNetworkMessage("Chọn dịch vụ khám phù hợp.");
            return;
        }
        JSONObject bookData = new JSONObject();
        try {
            bookData.put("doctorId", doctor.getId());
            if (selectedSlot.getAssignmentId() > 0) bookData.put("assignmentId", selectedSlot.getAssignmentId());
            bookData.put("serviceId", consultationServices.get(serviceIndex).optInt("id"));
            bookData.put("specialtyId", doctor.getSpecialtyId());
            bookData.put("appointmentDate", date);
            bookData.put("timeSlot", slot);
            bookData.put("symptoms", symptoms);
            if (rescheduleAppointment != null) {
                bookData.put("appointmentId", rescheduleAppointment.getId());
                bookData.put("reason", symptoms);
            }
            boolean followUp = staffPlanId > 0 || rbFollowUp.isChecked();
            bookData.put("appointmentType", followUp ? "Tái khám" : "Khám lần đầu");
            if (followUp) bookData.put("followUpPlanId", staffPlanId > 0 ? staffPlanId : selectedPlanId);
            if (staffPatientId > 0) bookData.put("patientId", staffPatientId);
        } catch (org.json.JSONException e) {
            showNetworkMessage("Không thể gửi lịch hẹn.");
            return;
        }

        btnConfirmBooking.setEnabled(false);
        String action = rescheduleAppointment == null ? "APPOINTMENT_CREATE" : "APPOINTMENT_RESCHEDULE";
        TcpClient.sendRequest(action, bookData, new TcpClient.ResponseCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                showSuccessBookingDialog(response.optString("appointmentCode"), doctor.getFullName(), date, slot);
            }

            @Override
            public void onError(String message) {
                showNetworkMessage(message);
                loadTimeSlots();
            }
        });
    }

    private void showSuccessBookingDialog(String code, String doctorName, String date, String timeSlot) {
        new AlertDialog.Builder(this)
                .setTitle(rescheduleAppointment == null ? "Đã đặt lịch khám" : "Đã đổi lịch khám")
                .setMessage("• Mã lịch hẹn: " + code + "\n" +
                        "• Bác sĩ: " + doctorName + "\n" +
                        "• Ngày khám: " + date + "\n" +
                        "• Khung giờ: " + timeSlot + "\n\n" +
                        "[Giao thức TCP/IP]: Server đã lưu lịch hẹn và cấp mã số thành công!\nVui lòng đến trước 15 phút để làm thủ tục tiếp nhận.")
                .setPositiveButton("Xem lịch hẹn của tôi", (dialog, which) -> finish())
                .setCancelable(false)
                .show();
    }
}
