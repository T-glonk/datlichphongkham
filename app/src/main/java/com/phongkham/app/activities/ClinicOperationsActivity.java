package com.phongkham.app.activities;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.phongkham.app.network.TcpClient;
import com.phongkham.app.utils.SessionManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class ClinicOperationsActivity extends AppCompatActivity {
    private String role;
    private LinearLayout rows;
    private SessionManager session;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        session = new SessionManager(this);
        role = session.getRole();
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        page.setPadding(padding, padding, padding, padding);
        scroll.addView(page);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("Vận hành phòng khám");
        title.setTextSize(24);
        page.addView(title);
        if (is("OWNER", "HR_MANAGER")) section(page, "Nhân sự", "EMPLOYEE_LIST");
        if (is("OWNER", "OPS_MANAGER", "FACILITY", "NURSE")) {
            section(page, "Cơ sở vật chất", "ASSET_LIST");
            section(page, "Đề xuất vật tư", "PROPOSAL_LIST");
        }
        if (is("OWNER", "OPS_MANAGER", "ACCOUNTANT")) section(page, "Bảng lương", "PAYROLL_LIST");
        if (is("ACCOUNTANT")) section(page, "Đối soát chi vật tư", "PROPOSAL_LIST");
        if (is("OWNER", "ACCOUNTANT")) section(page, "Điều chỉnh thanh toán", "PAYMENT_ADJUSTMENT_LIST");
        if (is("OWNER", "OPS_MANAGER")) {
            button(page, "Báo cáo vận hành", this::chooseReport);
            section(page, "Danh mục dịch vụ", "CATALOG_LIST");
            section(page, "Phòng khám", "ROOM_LIST");
        }
        if (is("NURSE")) section(page, "Dịch vụ được chỉ định", "CLINICAL_SERVICE_QUEUE");
        if (is("OWNER")) button(page, "Ngưỡng đổi và hủy lịch", () -> form("CLINIC_SET_CANCELLATION_HOURS",
                "Ngưỡng đổi hoặc hủy lịch của bệnh nhân", "ASSET_LIST", new JSONObject(),
                new String[]{"hours"}, new String[]{"Số giờ trước cuộc hẹn (0–48)"}));
        if (is("HR_MANAGER", "OPS_MANAGER")) {
            button(page, "Lịch ca và phân ca", () -> startActivity(new Intent(this, ClinicScheduleActivity.class)));
        }
        if (is("HR_MANAGER", "OPS_MANAGER", "FACILITY")) {
            button(page, "Đăng xuất", () -> {
                session.logout();
                startActivity(new Intent(this, AuthActivity.class));
                finish();
            });
        } else {
            button(page, "Quay lại", this::finish);
        }
        rows = column();
        page.addView(rows);
    }

    private String reportCsv;

    private void chooseReport() {
        LinearLayout fields = column();
        EditText from = new EditText(this);
        from.setHint("Từ ngày YYYY-MM-DD");
        EditText to = new EditText(this);
        to.setHint("Đến ngày YYYY-MM-DD");
        fields.addView(from);
        fields.addView(to);
        new AlertDialog.Builder(this).setTitle("Báo cáo vận hành theo kỳ").setView(fields)
                .setPositiveButton("Xem", (dialog, which) -> send("REPORT_SUMMARY",
                        data("from", from.getText().toString(), "to", to.getText().toString()), this::showReport))
                .setNegativeButton("Đóng", null).show();
    }

    private void showReport(JSONObject response) {
        JSONObject summary = response.optJSONObject("data");
        if (summary == null) return;
        String count = "Tổng lịch " + summary.optInt("appointments") + "\nĐã khám " + summary.optInt("completed")
                + "\nBáo bận " + summary.optInt("absences") + "\nLượt thay " + summary.optInt("replacements")
                + "\nTài sản cần xử lý " + summary.optInt("assetIssues")
                + "\nĐề xuất chờ duyệt " + summary.optInt("pendingProposals");
        if (summary.has("revenue")) count += "\nDoanh thu " + summary.optLong("revenue") + " ₫";
        StringBuilder csv = new StringBuilder("Ngày,Lịch hẹn,Đã khám,Đã hủy");
        boolean finance = summary.has("revenue");
        if (finance) csv.append(",Doanh thu VND");
        JSONArray rows = summary.optJSONArray("daily");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject day = rows.optJSONObject(i);
            csv.append('\n').append(day.optString("date")).append(',').append(day.optInt("appointments"))
                    .append(',').append(day.optInt("completed")).append(',').append(day.optInt("cancelled"));
            if (finance) csv.append(',').append(day.optLong("revenue"));
        }
        new AlertDialog.Builder(this).setTitle("Báo cáo vận hành").setMessage(count)
                .setPositiveButton("Xuất CSV", (dialog, which) -> {
                    reportCsv = csv.toString();
                    Intent output = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    output.addCategory(Intent.CATEGORY_OPENABLE);
                    output.setType("text/csv");
                    output.putExtra(Intent.EXTRA_TITLE, "bao-cao-van-hanh.csv");
                    startActivityForResult(output, 604);
                }).setNegativeButton("Đóng", null).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 604 || result != RESULT_OK || data == null || data.getData() == null || reportCsv == null) return;
        try (java.io.OutputStream output = getContentResolver().openOutputStream(data.getData())) {
            if (output == null) throw new java.io.IOException();
            output.write(reportCsv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Toast.makeText(this, "Đã xuất báo cáo", Toast.LENGTH_SHORT).show();
        } catch (java.io.IOException ex) {
            Toast.makeText(this, "Không thể lưu báo cáo", Toast.LENGTH_LONG).show();
        } finally {
            reportCsv = null;
        }
    }

    private void section(LinearLayout parent, String label, String action) {
        button(parent, label, () -> load(action));
    }

    private void load(String action) {
        send(action, null, response -> {
            rows.removeAllViews();
            if ("CATALOG_LIST".equals(action)) button(rows, "Thêm dịch vụ", () -> catalogForm(new JSONObject()));
            if ("ROOM_LIST".equals(action)) button(rows, "Thêm phòng", () -> roomForm(new JSONObject()));
            if ("EMPLOYEE_LIST".equals(action) && is("HR_MANAGER")) {
                button(rows, "Thêm hồ sơ nhân sự", () -> employeeForm(new JSONObject()));
            }
            if ("ASSET_LIST".equals(action) && is("OPS_MANAGER", "FACILITY")) {
                button(rows, "Thêm tài sản hoặc vật tư", () -> form("ASSET_ADD", "Thêm tài sản",
                        "ASSET_LIST", new JSONObject(), new String[]{"name", "room", "quantity"},
                        new String[]{"Tên", "Phòng P101–P105", "Số lượng"}));
            }
            if ("PAYROLL_LIST".equals(action) && is("ACCOUNTANT")) {
                button(rows, "Lập bảng lương", () -> form("PAYROLL_PREPARE", "Lập bảng lương",
                        "PAYROLL_LIST", new JSONObject(), new String[]{"employeeId", "from", "to"},
                        new String[]{"Mã hồ sơ nhân sự (số)", "Từ ngày YYYY-MM-DD", "Đến ngày YYYY-MM-DD"}));
                button(rows, "Tra mã hồ sơ nhân sự", () -> chooseEmployeeForPayroll());
            }
            JSONArray data = response.optJSONArray("data");
            for (int i = 0; data != null && i < data.length(); i++) {
                JSONObject row = data.optJSONObject(i);
                button(rows, rowLabel(action, row), () -> rowActions(action, row));
            }
            if (data == null || data.length() == 0) {
                TextView empty = new TextView(this);
                empty.setText("Chưa có dữ liệu.");
                rows.addView(empty);
            }
        });
    }

    private void chooseEmployeeForPayroll() {
        send("EMPLOYEE_LIST", null, response -> {
            JSONArray data = response.optJSONArray("data");
            if (data == null) return;
            java.util.List<String> names = new java.util.ArrayList<>();
            java.util.List<Integer> ids = new java.util.ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject entry = data.optJSONObject(i);
                if (entry.optLong("shiftRate") <= 0) continue;
                ids.add(entry.optInt("id"));
                names.add(entry.optString("fullName") + " · #" + entry.optInt("id"));
            }
            if (ids.isEmpty()) {
                Toast.makeText(this, "Chưa có nhân sự được thiết lập đơn giá ca.", Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this).setTitle("Chọn nhân sự")
                    .setItems(names.toArray(new String[0]), (dialog, index) ->
                            form("PAYROLL_PREPARE", "Lập bảng lương", "PAYROLL_LIST",
                                    data("employeeId", ids.get(index)), new String[]{"from", "to", "adjustment", "adjustmentReason", "evidence"},
                                    new String[]{"Từ ngày YYYY-MM-DD", "Đến ngày YYYY-MM-DD", "Điều chỉnh VND (nếu có)", "Lý do điều chỉnh", "Mã chứng từ"}))
                    .setNegativeButton("Đóng", null).show();
        });
    }

    private String rowLabel(String action, JSONObject row) {
        int id = row.optInt("id");
        switch (action) {
            case "EMPLOYEE_LIST":
                return "#" + id + " · " + row.optString("fullName") + " · " + label(row.optString("employeeType"));
            case "CATALOG_LIST":
            case "ROOM_LIST":
                return row.optString("code") + " · " + row.optString("name");
            case "CLINICAL_SERVICE_QUEUE":
                return row.optString("name");
            case "ASSET_LIST":
                return row.optString("name") + " · " + row.optString("room") + " · " + label(row.optString("status"));
            case "PAYMENT_ADJUSTMENT_LIST":
                return row.optString("paymentCode") + " · " + row.optLong("amount") + " ₫ · " + label(row.optString("status"));
            case "PROPOSAL_LIST":
                return "#" + id + " · " + row.optString("name") + " · " + label(row.optString("status"));
            default:
                return "#" + id + " · " + row.optString("name") + " · " + label(row.optString("status"));
        }
    }

    private void rowActions(String action, JSONObject row) {
        int id = row.optInt("id");
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(rowLabel(action, row))
                .setNegativeButton("Đóng", null);
        switch (action) {
            case "EMPLOYEE_LIST":
                dialog.setMessage("SĐT " + row.optString("phone") + " · " + label(row.optString("status")));
                if (is("OWNER") && row.optInt("accountId") == 0) {
                    dialog.setNeutralButton("Cấp tài khoản", (d, which) -> form("ACCOUNT_CREATE_EMPLOYEE",
                            "Cấp tài khoản đã phê duyệt", action, data("employeeId", id),
                            new String[]{"email", "password", "specialtyId", "degree"},
                            new String[]{"Email", "Mật khẩu ban đầu", "Mã chuyên khoa (bác sĩ)", "Bằng cấp (bác sĩ)"}));
                }
                if (is("HR_MANAGER") && !isProtected(row.optString("employeeType"))) {
                    dialog.setPositiveButton("Cập nhật", (d, which) -> employeeForm(row));
                } else if (is("OWNER")) {
                    dialog.setPositiveButton("Đặt đơn giá ca", (d, which) -> form("EMPLOYEE_SET_RATE",
                            "Đơn giá VND", action, data("id", id), new String[]{"shiftRate"}, new String[]{"Đơn giá mỗi ca"}));
                }
                break;
            case "ASSET_LIST":
                String maintenanceDue = row.optString("maintenanceDueDate");
                dialog.setMessage("Số lượng " + row.optInt("quantity") + "\n" + row.optString("note")
                        + (row.has("affectedBookings")
                            ? "\nLịch hẹn có thể bị ảnh hưởng: " + row.optLong("affectedBookings") : "")
                        + (maintenanceDue.isEmpty() ? "" : "\nHạn kiểm tra bảo trì: " + maintenanceDue));
                if (is("FACILITY", "NURSE", "OPS_MANAGER")) {
                    dialog.setPositiveButton("Ghi tình trạng", (d, which) -> selectAssetStatus(row));
                }
                if (is("FACILITY", "NURSE", "OPS_MANAGER")) {
                    dialog.setNeutralButton("Thao tác vật tư", (d, which) -> stockActions(id));
                }
                break;
            case "PROPOSAL_LIST":
                dialog.setMessage("Số lượng " + row.optInt("quantity") + " · " + label(row.optString("urgency"))
                        + "\nLý do: " + row.optString("reason") + "\n" + row.optString("reviewNote"));
                if (is("ACCOUNTANT") && "APPROVED".equals(row.optString("status")) && !row.has("expenseAt")) {
                    dialog.setPositiveButton("Đối soát chi", (d, which) -> form("PROPOSAL_EXPENSE",
                            "Hạn mức " + row.optLong("approvedLimit") + " ₫", action, data("id", id),
                            new String[]{"amount", "document"}, new String[]{"Số tiền thực chi", "Mã chứng từ"}));
                }
                if (is("OWNER") && "PENDING".equals(row.optString("status"))) {
                    dialog.setPositiveButton("Duyệt", (d, which) -> reviewProposal(id, "APPROVED"));
                    dialog.setNeutralButton("Từ chối", (d, which) -> reviewProposal(id, "REJECTED"));
                }
                break;
            case "CATALOG_LIST":
                dialog.setMessage(row.optString("bodyRegion") + " · " + row.optLong("fee") + " ₫")
                        .setPositiveButton("Sửa dịch vụ", (d, which) -> catalogForm(row));
                break;
            case "ROOM_LIST":
                dialog.setMessage(row.optString("status") + " · Sức chứa " + row.optInt("capacity"))
                        .setPositiveButton("Sửa phòng", (d, which) -> roomForm(row));
                break;
            case "CLINICAL_SERVICE_QUEUE":
                boolean prepared = row.optBoolean("prepared");
                String provider = row.optString("externalProvider");
                JSONObject order = data("appointmentId", row.optInt("appointmentId"), "orderId", id);
                dialog.setMessage("Phòng " + row.optString("room") + (provider.isEmpty() ? "" : " · " + provider));
                if (!prepared && provider.isEmpty()) {
                    dialog.setPositiveButton("Đã chuẩn bị thiết bị", (d, which) ->
                            send("SERVICE_ORDER_PREPARE", order, response -> load(action)));
                } else {
                    dialog.setPositiveButton("Ghi kết quả", (d, which) ->
                            form("SERVICE_ORDER_COMPLETE", "Kết quả dịch vụ", action, order,
                                    new String[]{"resultText"}, new String[]{"Kết quả thực hiện"}));
                }
                break;
            case "PAYMENT_ADJUSTMENT_LIST":
                dialog.setMessage("Lý do " + row.optString("reason") + "\nChứng từ " + row.optString("evidence"));
                if (is("OWNER") && "PENDING".equals(row.optString("status"))) {
                    dialog.setPositiveButton("Duyệt", (d, which) -> adjustmentDecision(id, "APPROVED"));
                    dialog.setNeutralButton("Từ chối", (d, which) -> adjustmentDecision(id, "REJECTED"));
                }
                if (is("ACCOUNTANT") && "APPROVED".equals(row.optString("status"))) {
                    dialog.setPositiveButton("Ghi nhận đã hoàn", (d, which) -> form("PAYMENT_ADJUSTMENT_APPLY",
                            "Ghi nhận chứng từ hoàn tiền", action, data("id", id),
                            new String[]{"reference"}, new String[]{"Mã chứng từ hoàn tiền"}));
                }
                break;
            default:
                String current = row.optString("status");
                dialog.setMessage(row.optString("from") + " – " + row.optString("to") + "\n"
                        + row.optInt("shiftCount") + " ca · " + row.optLong("total") + " ₫\n"
                        + "Điều chỉnh " + row.optLong("adjustment") + " ₫ · " + row.optString("adjustmentReason")
                        + "\nChứng từ " + row.optString("evidence") + "\n" + row.optString("lastNote"));
                if ("DRAFT".equals(current) && is("OPS_MANAGER")) payrollDecision(dialog, id, "REVIEWED", "Kiểm soát");
                else if ("REVIEWED".equals(current) && is("OWNER")) payrollDecision(dialog, id, "APPROVED", "Phê duyệt");
                else if ("APPROVED".equals(current) && is("ACCOUNTANT")) payrollDecision(dialog, id, "PAID", "Ghi đã chi");
        }
        dialog.show();
    }

    private void catalogForm(JSONObject row) {
        form("CATALOG_SERVICE_SAVE", "Cấu hình dịch vụ", "CATALOG_LIST", row,
                new String[]{"code", "name", "type", "specialtyId", "bodyRegion", "fee", "inHouse", "active"},
                new String[]{"Mã", "Tên", "CONSULTATION / DIAGNOSTIC / PROCEDURE",
                        "Mã chuyên khoa (0 nếu dùng chung)", "Vùng cơ thể", "Giá VND", "Thực hiện nội bộ (1/0)", "Hoạt động (1/0)"});
    }

    private void roomForm(JSONObject row) {
        form("ROOM_SAVE", "Cấu hình phòng", "ROOM_LIST", row,
                new String[]{"code", "name", "type", "status", "capacity"},
                new String[]{"Mã phòng", "Tên", "CLINIC / PROCEDURE / SUPPORT",
                        "ACTIVE / MAINTENANCE / INACTIVE", "Sức chứa"});
    }

    private void employeeForm(JSONObject row) {
        int id = row.optInt("id");
        String[] types = {"DOCTOR", "NURSE", "STAFF", "FACILITY", "ACCOUNTANT", "HR_MANAGER", "OPS_MANAGER", "ADMIN"};
        String[] labels = new String[types.length];
        for (int i = 0; i < types.length; i++) labels[i] = label(types[i]);
        if (id != 0 && row.optInt("accountId") > 0) {
            employeeDetails(row, row.optString("employeeType"));
        } else {
            new AlertDialog.Builder(this).setTitle("Chọn loại nhân sự")
                    .setItems(labels, (dialog, index) -> employeeDetails(row, types[index]))
                    .setNegativeButton("Hủy", null).show();
        }
    }

    private void employeeDetails(JSONObject row, String type) {
        JSONObject fields = data("id", row.optInt("id"), "employeeType", type,
                "fullName", row.optString("fullName"), "phone", row.optString("phone"));
        form("EMPLOYEE_SAVE", "Hồ sơ nhân sự", "EMPLOYEE_LIST", fields,
                new String[]{"fullName", "phone"}, new String[]{"Họ tên", "Số điện thoại"});
    }

    private void stockActions(int id) {
        Runnable count = () -> form("ASSET_COUNT", "Ghi nhập hoặc xuất vật tư", "ASSET_LIST", data("id", id),
                new String[]{"delta", "document", "note"}, new String[]{"Số lượng dương để nhập, âm để xuất", "Chứng từ", "Lý do"});
        if (is("OPS_MANAGER")) {
            count.run();
        } else if (is("NURSE")) {
            selectProposalUrgency(id);
        } else {
            new AlertDialog.Builder(this).setTitle("Vật tư")
                    .setItems(new String[]{"Nhập hoặc xuất", "Đề xuất vật tư"}, (dialog, which) -> {
                        if (which == 0) count.run();
                        else selectProposalUrgency(id);
                    }).setNegativeButton("Đóng", null).show();
        }
    }

    private void selectAssetStatus(JSONObject asset) {
        String[] codes = {"AVAILABLE", "BROKEN", "LOW_STOCK", "OUT_OF_STOCK", "MAINTENANCE"};
        String[] labels = new String[codes.length];
        for (int i = 0; i < codes.length; i++) labels[i] = label(codes[i]);
        new AlertDialog.Builder(this).setTitle("Tình trạng tài sản")
                .setItems(labels, (dialog, index) -> {
                    JSONObject change = data("id", asset.optInt("id"), "status", codes[index]);
                    if (is("FACILITY", "OPS_MANAGER")) {
                        form("ASSET_SET_STATUS", labels[index], "ASSET_LIST",
                                data("id", asset.optInt("id"), "status", codes[index],
                                        "maintenanceDueDate", asset.optString("maintenanceDueDate")),
                                new String[]{"note", "maintenanceDueDate"},
                                new String[]{"Ghi chú", "Hạn kiểm tra bảo trì (YYYY-MM-DD)"});
                    } else {
                        form("ASSET_SET_STATUS", labels[index], "ASSET_LIST", change,
                                new String[]{"note"}, new String[]{"Ghi chú"});
                    }
                })
                .setNegativeButton("Hủy", null).show();
    }

    private void selectProposalUrgency(int id) {
        new AlertDialog.Builder(this).setTitle("Mức khẩn của đề xuất")
                .setItems(new String[]{"Bình thường", "Khẩn"}, (dialog, index) ->
                        form("PROPOSAL_CREATE", "Đề xuất vật tư", "PROPOSAL_LIST",
                                data("assetId", id, "urgency", index == 0 ? "NORMAL" : "URGENT"),
                                new String[]{"quantity", "reason"}, new String[]{"Số lượng", "Lý do"}))
                .setNegativeButton("Hủy", null).show();
    }

    private void reviewProposal(int id, String decision) {
        form("PROPOSAL_REVIEW", "Xử lý đề xuất", "PROPOSAL_LIST", data("id", id, "decision", decision),
                "APPROVED".equals(decision) ? new String[]{"note", "approvedLimit"} : new String[]{"note"},
                "APPROVED".equals(decision) ? new String[]{"Lý do xử lý", "Hạn mức đã duyệt VND"} : new String[]{"Lý do xử lý"});
    }

    private void adjustmentDecision(int id, String decision) {
        form("PAYMENT_ADJUSTMENT_REVIEW", "Phê duyệt điều chỉnh", "PAYMENT_ADJUSTMENT_LIST",
                data("id", id, "decision", decision), new String[]{"note"}, new String[]{"Lý do quyết định"});
    }

    private void payrollDecision(AlertDialog.Builder dialog, int id, String status, String label) {
        dialog.setPositiveButton(label, (d, which) -> form("PAYROLL_TRANSITION", label, "PAYROLL_LIST",
                data("id", id, "status", status), new String[]{"note"}, new String[]{"Nội dung xác nhận"}));
    }

    private void form(String action, String title, String section, JSONObject data, String[] keys, String[] labels) {
        LinearLayout layout = column();
        EditText[] fields = new EditText[keys.length];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = new EditText(this);
            fields[i].setHint(labels[i]);
            if ("password".equals(keys[i])) fields[i].setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            fields[i].setText(data.optString(keys[i]));
            layout.addView(fields[i]);
        }
        new AlertDialog.Builder(this).setTitle(title).setView(layout).setPositiveButton("Lưu", (dialog, which) -> {
            try {
                for (int i = 0; i < fields.length; i++) data.put(keys[i], fields[i].getText().toString().trim());
            } catch (JSONException e) {
                Toast.makeText(this, "Không thể gửi thông tin.", Toast.LENGTH_SHORT).show();
                return;
            }
            send(action, data, response -> load(section));
        }).setNegativeButton("Hủy", null).show();
    }

    private LinearLayout column() {
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private void button(LinearLayout parent, String text, Runnable click) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(v -> click.run());
        parent.addView(button);
    }

    private boolean is(String... roles) {
        for (String accepted : roles) if (accepted.equals(role)) return true;
        return false;
    }

    private boolean isProtected(String type) {
        return "OWNER".equals(type) || "ADMIN".equals(type) || "HR_MANAGER".equals(type) || "OPS_MANAGER".equals(type);
    }

    private static JSONObject data(Object... fields) {
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < fields.length; i += 2) result.put((String) fields[i], fields[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return result;
    }

    private static String label(String value) {
        switch (value) {
            case "OWNER": return "Chủ phòng khám";
            case "ADMIN": return "Admin";
            case "DOCTOR": return "Bác sĩ";
            case "NURSE": return "Điều dưỡng";
            case "STAFF": return "Lễ tân";
            case "FACILITY": return "Kỹ thuật";
            case "ACCOUNTANT": return "Kế toán";
            case "HR_MANAGER": return "Quản lý nhân sự";
            case "OPS_MANAGER": return "Quản lý vận hành";
            case "ACTIVE": return "Đang làm";
            case "AVAILABLE": return "Hoạt động";
            case "BROKEN": return "Hỏng";
            case "LOW_STOCK": return "Sắp hết";
            case "OUT_OF_STOCK": return "Đã hết";
            case "MAINTENANCE": return "Bảo trì";
            case "DRAFT": return "Chờ kiểm soát";
            case "REVIEWED": return "Đã kiểm soát";
            case "APPROVED": return "Đã duyệt";
            case "REJECTED": return "Đã từ chối";
            case "PAID": return "Đã chi";
            case "PENDING": return "Chờ duyệt";
            case "APPLIED": return "Đã hoàn";
            case "URGENT": return "Khẩn";
            case "NORMAL": return "Bình thường";
            default: return value;
        }
    }

    private void send(String action, JSONObject data, java.util.function.Consumer<JSONObject> success) {
        TcpClient.sendRequest(action, data, new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                if (!isFinishing()) success.accept(response);
            }
            @Override public void onError(String message) {
                if (!isFinishing()) Toast.makeText(ClinicOperationsActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
