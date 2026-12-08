package com.phongkham.app.activities.staff;

import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.phongkham.app.R;
import com.phongkham.app.models.Appointment;
import com.phongkham.app.network.ClinicApi;
import com.phongkham.app.network.TcpClient;

import org.json.JSONObject;

import java.text.NumberFormat;
import java.util.Locale;

public class StaffInvoiceActivity extends AppCompatActivity {
    private static final String[] METHODS = {"CASH", "TRANSFER", "CARD"};
    private EditText consultationFee, serviceFee;
    private TextView totalAmount;
    private Spinner paymentMethod;
    private Button submit;
    private Appointment appointment;
    private String status;
    private JSONObject invoice;
    private long outstanding;
    private boolean requestInProgress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_staff_invoice);
        appointment = (Appointment) getIntent().getSerializableExtra("appointment");
        findViewById(R.id.ivBack).setOnClickListener(v -> finish());
        consultationFee = findViewById(R.id.etConsultationFee);
        serviceFee = findViewById(R.id.etTestFee);
        totalAmount = findViewById(R.id.tvTotalAmount);
        paymentMethod = findViewById(R.id.spinnerPaymentMethod);
        submit = findViewById(R.id.btnConfirmPayment);
        consultationFee.setEnabled(false);
        serviceFee.setEnabled(false);
        submit.setEnabled(false);
        paymentMethod.setEnabled(false);
        paymentMethod.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Tiền mặt", "Chuyển khoản", "Thẻ"}));
        if (appointment == null) return;

        ((TextView) findViewById(R.id.tvInvoicePatient)).setText("Bệnh nhân: " + appointment.getPatientName());
        ((TextView) findViewById(R.id.tvInvoiceDoctor)).setText("Bác sĩ: " + appointment.getDoctorName());
        ((TextView) findViewById(R.id.tvInvoiceCode)).setText("Mã lượt khám: " + appointment.getAppointmentCode());

        submit.setOnClickListener(v -> {
            if ("DRAFT".equals(status)) request("INVOICE_CREATE", null);
            else if (canCollect()) collectPayment(METHODS[paymentMethod.getSelectedItemPosition()]);
        });
        findViewById(R.id.btnViewReceipts).setOnClickListener(v -> showReceipts());
        request("INVOICE_GET", null);
    }

    private void request(String action, String method) {
        if (requestInProgress) return;
        requestInProgress = true;
        submit.setEnabled(false);
        ClinicApi.appointmentAction(action, appointment.getId(), method == null ? null : "method", method,
                invoiceCallback(action));
    }

    private TcpClient.ResponseCallback invoiceCallback(String action) {
        return new TcpClient.ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {
                requestInProgress = false;
                JSONObject current = response.optJSONObject("data");
                if (current == null || isFinishing()) return;
                showInvoice(current);
                JSONObject receipt = response.optJSONObject("receipt");
                if (receipt != null) showReceipt(receipt);
            }

            @Override public void onError(String message) {
                requestInProgress = false;
                Toast.makeText(StaffInvoiceActivity.this, message, Toast.LENGTH_LONG).show();
                submit.setEnabled("DRAFT".equals(status) || canCollect());
                if (!"INVOICE_GET".equals(action)) request("INVOICE_GET", null);
            }
        };
    }

    private boolean canCollect() {
        return "ISSUED".equals(status) || "PARTIAL".equals(status);
    }

    private void collectPayment(String method) {
        android.widget.LinearLayout fields = new android.widget.LinearLayout(this);
        fields.setOrientation(android.widget.LinearLayout.VERTICAL);
        EditText amount = new EditText(this);
        amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        amount.setHint("Số tiền VND");
        amount.setText(String.valueOf(outstanding));
        fields.addView(amount);
        EditText reference = new EditText(this);
        reference.setHint("Mã tham chiếu giao dịch");
        android.widget.CheckBox confirmed = new android.widget.CheckBox(this);
        confirmed.setText("Đã đối soát và nhận được chuyển khoản");
        if ("TRANSFER".equals(method)) {
            fields.addView(reference);
            fields.addView(confirmed);
        }
        new androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Ghi nhận thanh toán").setView(fields)
                .setPositiveButton("Ghi nhận", (dialog, which) -> {
                    JSONObject data = new JSONObject();
                    try {
                        data.put("appointmentId", appointment.getId());
                        data.put("method", method);
                        data.put("amount", amount.getText().toString());
                        data.put("reference", reference.getText().toString());
                        data.put("confirmed", confirmed.isChecked());
                    } catch (org.json.JSONException e) {
                        return;
                    }
                    requestInProgress = true;
                    submit.setEnabled(false);
                    TcpClient.sendRequest("PAYMENT_CREATE", data, invoiceCallback("PAYMENT_CREATE"));
                }).setNegativeButton("Hủy", null).show();
    }

    private void showReceipts() {
        org.json.JSONArray receipts = invoice == null ? null : invoice.optJSONArray("receipts");
        if (receipts == null || receipts.length() == 0) return;
        String[] names = new String[receipts.length()];
        for (int i = 0; i < names.length; i++) {
            JSONObject item = receipts.optJSONObject(i);
            names[i] = item.optString("paymentCode") + " · " + currency(item.optLong("amount"));
        }
        new androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Biên nhận")
                .setItems(names, (dialog, which) -> showReceipt(receipts.optJSONObject(which)))
                .setNegativeButton("Đóng", null).show();
    }

    private void showReceipt(JSONObject receipt) {
        String identifier = receipt.optString("paymentCode");
        String text = "Phòng khám Lê Lợi\nBiên nhận " + identifier + "\nLượt khám " + appointment.getAppointmentCode()
                + "\nSố tiền đã thu " + currency(receipt.optLong("amount"))
                + "\nPhương thức " + receipt.optString("method") + "\nThời điểm " + receipt.optString("paidAt")
                + (receipt.optLong("refunded") > 0 ? "\nĐã hoàn " + currency(receipt.optLong("refunded")) : "");
        new androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Biên nhận thanh toán").setMessage(text)
                .setPositiveButton("In hoặc lưu PDF", (dialog, which) -> {
                    android.webkit.WebView document = new android.webkit.WebView(this);
                    document.setWebViewClient(new android.webkit.WebViewClient() {
                        @Override public void onPageFinished(android.webkit.WebView view, String url) {
                            android.print.PrintManager printer = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
                            if (printer != null) printer.print(identifier, view.createPrintDocumentAdapter(identifier), null);
                        }
                    });
                    document.loadDataWithBaseURL(null, "<html><meta charset='utf-8'><body style='white-space:pre-line'>"
                            + android.text.TextUtils.htmlEncode(text) + "</body></html>", "text/html", "UTF-8", null);
                })                .setNeutralButton("Đề nghị hoàn tiền", (dialog, which) -> requestRefund(receipt))
                .setNegativeButton("Đóng", null).show();
    }

    private void requestRefund(JSONObject receipt) {
        android.widget.LinearLayout fields = new android.widget.LinearLayout(this);
        fields.setOrientation(android.widget.LinearLayout.VERTICAL);
        EditText amount = new EditText(this);
        amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        amount.setHint("Số tiền hoàn (VND)");
        EditText evidence = new EditText(this);
        evidence.setHint("Mã chứng từ");
        EditText reason = new EditText(this);
        reason.setHint("Lý do");
        fields.addView(amount);
        fields.addView(evidence);
        fields.addView(reason);
        new androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Đề nghị điều chỉnh thanh toán")
                .setView(fields).setPositiveButton("Gửi phê duyệt", (dialog, which) -> {
                    JSONObject data = new JSONObject();
                    try {
                        data.put("paymentId", receipt.optInt("id"));
                        data.put("amount", amount.getText().toString());
                        data.put("evidence", evidence.getText().toString());
                        data.put("reason", reason.getText().toString());
                    } catch (org.json.JSONException e) {
                        return;
                    }
                    TcpClient.sendRequest("PAYMENT_ADJUSTMENT_REQUEST", data, new TcpClient.ResponseCallback() {
                        @Override public void onSuccess(JSONObject response) {
                            Toast.makeText(StaffInvoiceActivity.this, "Đã gửi phê duyệt", Toast.LENGTH_SHORT).show();
                        }
                        @Override public void onError(String message) {
                            Toast.makeText(StaffInvoiceActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                    });
                }).setNegativeButton("Hủy", null).show();
    }

    private static String currency(long amount) {
        return NumberFormat.getIntegerInstance(new Locale("vi", "VN")).format(amount) + " ₫";
    }


    private void showInvoice(JSONObject invoice) {
        this.invoice = invoice;
        status = invoice.optString("status");
        outstanding = invoice.optLong("outstanding");
        org.json.JSONArray receipts = invoice.optJSONArray("receipts");
        findViewById(R.id.btnViewReceipts).setEnabled(receipts != null && receipts.length() > 0);
        consultationFee.setText(String.valueOf(invoice.optLong("consultationFee")));
        serviceFee.setText(String.valueOf(invoice.optLong("serviceFee")));
        String formatted = NumberFormat.getIntegerInstance(new Locale("vi", "VN")).format(invoice.optLong("total"));
        totalAmount.setText(formatted + " ₫ · Còn phải thu " + currency(outstanding));
        paymentMethod.setEnabled(canCollect());
        submit.setEnabled("DRAFT".equals(status) || canCollect());
        if ("PAID".equals(status)) {
            for (int i = 0; i < METHODS.length; i++) {
                if (METHODS[i].equals(invoice.optString("method"))) paymentMethod.setSelection(i);
            }
            submit.setText("Đã thanh toán");
        } else {
            submit.setText("DRAFT".equals(status) ? "Lập hóa đơn" : "Ghi nhận thanh toán");
        }
    }
}
