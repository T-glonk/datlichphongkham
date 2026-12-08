package com.phongkham.app.activities;

import android.app.DatePickerDialog;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.phongkham.app.network.TcpClient;
import com.phongkham.app.utils.DateTimeUtils;
import com.phongkham.app.utils.SessionManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class ClinicScheduleActivity extends AppCompatActivity {
    private String date;
    private String role;
    private SessionManager session;
    private Button day;
    private LinearLayout rows;
    private final List<JSONObject> doctors = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        session = new SessionManager(this);
        role = session.getRole();
        date = DateTimeUtils.getToday();
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("Lịch ca phòng khám");
        title.setTextSize(24);
        content.addView(title);
        day = addButton(content, date, this::chooseDate);
        if (role.equals("DOCTOR") || role.equals("NURSE") || role.equals("STAFF")) {
            addButton(content, "Gửi thời gian rảnh hoặc báo bận", this::availability);
        }
        if (role.equals("STAFF") || role.equals("HR_MANAGER")) {
            addButton(content, "Công bố ca làm việc", this::assign);
        }
        addButton(content, "Làm mới", this::load);
        addButton(content, "Quay lại", this::finish);
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        content.addView(rows);
        send("GET_DOCTORS", null, response -> {
            JSONArray data = response.optJSONArray("data");
            for (int i = 0; data != null && i < data.length(); i++) doctors.add(data.optJSONObject(i));
            load();
        });
    }

    private void chooseDate() {
        Calendar now = Calendar.getInstance();
        new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            date = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, dayOfMonth);
            day.setText(date);
            load();
        }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void load() {
        String requestedDate = date;
        if (role.equals("NURSE")) {
            rows.removeAllViews();
            showSupport();
            return;
        }
        send("SCHEDULE_LIST", data("date", date), response -> {
            if (!date.equals(requestedDate)) return;
            JSONObject payload = response.optJSONObject("data");
            if (payload == null) return;
            rows.removeAllViews();
            JSONArray assignments = payload.optJSONArray("assignments");
            for (int i = 0; assignments != null && i < assignments.length(); i++) {
                JSONObject shift = assignments.optJSONObject(i);
                TextView item = new TextView(this);
                item.setTextSize(16);
                item.setPadding(0, 16, 0, 6);
                item.setText(shiftLabel(shift.optString("shift")) + " · " + shift.optString("room")
                        + "\n" + doctorName(shift.optInt("doctorId")) + " · "
                        + ("CLINIC".equals(shift.optString("type")) ? "Ca khám" : "Ca trực"));
                rows.addView(item);
                if (role.equals("STAFF") || role.equals("HR_MANAGER")) addButton(rows, "Thêm nhân sự hỗ trợ", () -> offerSupport(shift));
                if (role.equals("OPS_MANAGER")) {
                    if (date.compareTo(DateTimeUtils.getToday()) < 0 && !shift.optBoolean("locked")) {
                        addButton(rows, "Xác nhận và khóa ca", () -> new AlertDialog.Builder(this)
                                .setTitle("Xác nhận ca đã hoàn thành")
                                .setPositiveButton("Khóa ca", (dialog, which) -> send("SHIFT_LOCK",
                                        data("id", shift.optInt("id")), ignored -> load()))
                                .setNegativeButton("Hủy", null).show());
                    } else if (!shift.optBoolean("locked")) addButton(rows, "Thay bác sĩ", () -> replaceDoctor(shift));
                }
            }
            if (assignments == null || assignments.length() == 0) {
                TextView empty = new TextView(this);
                empty.setText("Chưa có ca được công bố cho ngày này.");
                rows.addView(empty);
            }
            JSONArray availability = payload.optJSONArray("availability");
            for (int i = 0; availability != null && i < availability.length(); i++) {
                JSONObject entry = availability.optJSONObject(i);
                TextView item = new TextView(this);
                item.setText(doctorName(entry.optInt("doctorId")) + " · " + shiftLabel(entry.optString("shift"))
                        + (entry.optBoolean("available") ? " · Rảnh" : " · Báo bận"));
                rows.addView(item);
            }
            if (!role.equals("DOCTOR")) showSupport();
        });
    }

    private void availability() {
        LinearLayout form = form();
        Spinner shift = addChoices(form, new String[]{"Ca sáng · 07:00–14:00", "Ca chiều · 14:00–21:00"});
        Spinner available = addChoices(form, new String[]{"Rảnh", "Bận"});
        EditText reason = addField(form, "Lý do nếu báo bận");
        new AlertDialog.Builder(this).setTitle("Thời gian rảnh ngày " + date).setView(form)
                .setPositiveButton("Gửi", (dialog, which) -> send(role.equals("DOCTOR") ? "AVAILABILITY_SET" : "SUPPORT_AVAILABILITY_SET",
                        data("date", date, "shift", shiftCode(shift), "available", available.getSelectedItemPosition() == 0,
                                "reason", reason.getText().toString()), ignored -> load()))
                .setNegativeButton("Hủy", null).show();
    }

    private void assign() {
        if (doctors.isEmpty()) return;
        LinearLayout form = form();
        Spinner doctor = addChoices(form, doctorNames());
        Spinner shift = addChoices(form, new String[]{"Ca sáng · 07:00–14:00", "Ca chiều · 14:00–21:00"});
        Spinner type = addChoices(form, new String[]{"Ca khám", "Ca trực"});
        Spinner room = addChoices(form, new String[]{"P101", "P102", "P103", "P104", "P105"});
        EditText capacity = addField(form, "Số bệnh nhân tối đa mỗi khung");
        capacity.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        capacity.setText("3");
        new AlertDialog.Builder(this).setTitle("Phân ca ngày " + date).setView(form)
                .setPositiveButton("Công bố", (dialog, which) -> send("SHIFT_ASSIGN",
                        data("doctorId", doctors.get(doctor.getSelectedItemPosition()).optInt("id"),
                                "date", date, "shift", shiftCode(shift), "room", room.getSelectedItem(),
                                "type", type.getSelectedItemPosition() == 0 ? "CLINIC" : "ON_CALL",
                                "capacity", capacity.getText().toString()), ignored -> load()))
                .setNegativeButton("Hủy", null).show();
    }

    private void offerSupport(JSONObject shift) {
        new AlertDialog.Builder(this).setTitle("Thêm nhân sự hỗ trợ")
                .setItems(new String[]{"Điều dưỡng", "Lễ tân"}, (dialog, which) ->
                        chooseSupport(shift.optInt("id"), which == 0 ? "NURSE" : "STAFF", 0))
                .setNegativeButton("Đóng", null).show();
    }

    private void showSupport() {
        String requested = date;
        send("SHIFT_SUPPORT_LIST", data("date", date), response -> {
            if (!date.equals(requested)) return;
            JSONArray support = response.optJSONArray("data");
            for (int i = 0; support != null && i < support.length(); i++) {
                JSONObject row = support.optJSONObject(i);
                TextView view = new TextView(this);
                view.setPadding(0, 16, 0, 0);
                String type = "NURSE".equals(row.optString("role")) ? "Điều dưỡng" : "Lễ tân";
                view.setText(type + " · " + row.optString("name") + " · " + shiftLabel(row.optString("shift")));
                rows.addView(view);
                if (role.equals("OPS_MANAGER")) {
                    addButton(rows, "Thay người hỗ trợ", () -> chooseSupport(row.optInt("assignmentId"),
                            row.optString("role"), row.optInt("id")));
                }
            }
        });
    }

    private void chooseSupport(int shift, String supportRole, int replacement) {
        send("SHIFT_SUPPORT_CANDIDATES", data("assignmentId", shift, "role", supportRole), response -> {
            JSONArray candidates = response.optJSONArray("data");
            if (candidates == null || candidates.length() == 0) {
                Toast.makeText(this, "Chưa có nhân sự cùng vai trò còn rảnh.", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] names = new String[candidates.length()];
            for (int i = 0; i < names.length; i++) names[i] = candidates.optJSONObject(i).optString("name");
            new AlertDialog.Builder(this).setTitle("Chọn nhân sự")
                    .setItems(names, (dialog, which) -> {
                        int employee = candidates.optJSONObject(which).optInt("id");
                        if (replacement == 0) {
                            send("SHIFT_SUPPORT_ASSIGN", data("assignmentId", shift, "role", supportRole,
                                    "employeeId", employee), ignored -> load());
                            return;
                        }
                        LinearLayout form = form();
                        EditText reason = addField(form, "Lý do thay ca");
                        new AlertDialog.Builder(this).setTitle("Xác nhận người thay").setView(form)
                                .setPositiveButton("Xác nhận", (confirmation, button) ->
                                        send("SHIFT_SUPPORT_REPLACE", data("supportId", replacement,
                                                "employeeId", employee, "reason", reason.getText().toString()), ignored -> load()))
                                .setNegativeButton("Hủy", null).show();
                    }).setNegativeButton("Đóng", null).show();
        });
    }

    private void replaceDoctor(JSONObject shift) {
        int shiftId = shift.optInt("id");
        send("SHIFT_REPLACEMENT_CANDIDATES", data("assignmentId", shiftId), response -> {
            JSONArray candidates = response.optJSONArray("data");
            if (candidates == null || candidates.length() == 0) {
                Toast.makeText(this, "Chưa có bác sĩ cùng chuyên khoa còn rảnh cho ca đã báo bận.", Toast.LENGTH_SHORT).show();
                return;
            }
            LinearLayout form = form();
            String[] names = new String[candidates.length()];
            for (int i = 0; i < names.length; i++) names[i] = candidates.optJSONObject(i).optString("name");
            Spinner doctor = addChoices(form, names);
            EditText reason = addField(form, "Lý do thay thế");
            new AlertDialog.Builder(this).setTitle("Xác nhận thay ca").setView(form)
                    .setPositiveButton("Xác nhận", (dialog, which) -> send("SHIFT_REPLACE",
                            data("assignmentId", shiftId,
                                    "doctorId", candidates.optJSONObject(doctor.getSelectedItemPosition()).optInt("id"),
                                    "reason", reason.getText().toString()), ignored -> load()))
                    .setNegativeButton("Hủy", null).show();
        });
    }

    private String[] doctorNames() {
        return doctors.stream().map(doctor -> doctor.optString("fullName")).toArray(String[]::new);
    }

    private String doctorName(int id) {
        for (JSONObject doctor : doctors) if (doctor.optInt("id") == id) return doctor.optString("fullName");
        return "Bác sĩ #" + id;
    }

    private static String shiftLabel(String code) {
        return "AM".equals(code) ? "07:00–14:00" : "14:00–21:00";
    }

    private static String shiftCode(Spinner spinner) {
        return spinner.getSelectedItemPosition() == 0 ? "AM" : "PM";
    }

    private LinearLayout form() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        return form;
    }

    private EditText addField(LinearLayout parent, String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        parent.addView(field);
        return field;
    }

    private Spinner addChoices(LinearLayout parent, String[] values) {
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values));
        parent.addView(spinner);
        return spinner;
    }

    private Button addButton(LinearLayout parent, String label, Runnable click) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> click.run());
        parent.addView(button);
        return button;
    }

    private JSONObject data(Object... fields) {
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < fields.length; i += 2) result.put((String) fields[i], fields[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return result;
    }

    private void send(String action, JSONObject data, java.util.function.Consumer<JSONObject> success) {
        TcpClient.sendRequest(action, data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                if (!isFinishing()) success.accept(response);
            }
            @Override public void onError(String message) {
                if (!isFinishing()) Toast.makeText(ClinicScheduleActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
