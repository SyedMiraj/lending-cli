package com.primebank.lending;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** The SME menu operations, plus the values remembered between them. */
final class SmeOperations extends MerchantOperations {

    static final String BINDING_PATH = "/now-lending/api/merchant/v1/sme/customer/profile/post/binding";
    static final String ANSWERS_PATH = "/now-lending/api/merchant/v1/sme/assessment/post/answers";
    static final String ASSESSMENT_STATUS_PATH = "/now-lending/api/merchant/v1/sme/assessment/get/status";
    static final String ELIGIBILITY_PATH = "/now-lending/api/merchant/v1/sme/loan/get/eligibility";
    static final String INVOICE_PUSH_PATH = "/now-lending/api/merchant/v1/sme/invoice/post/push";
    static final String LOAN_DETAILS_PATH = "/now-lending/api/merchant/v1/sme/loan/get/details";
    static final String REPAYMENT_PATH = "/now-lending/api/merchant/v1/sme/loan/post/repayment";

    // Values carried from one operation to the next within a merchant session.
    private JsonNode lastBindingResponse;
    private String lastMobileNo;
    private String lastNid;
    private JsonNode lastAnswersResponse;
    private String lastAccountNumber;
    private String lastApplicationNo;
    private String lastInvoiceNo;
    private BigDecimal lastInvoiceAmount;
    private JsonNode lastLoanDetailsResponse;
    private String lastItemDescription;
    private String lastLoanId;
    private BigDecimal lastRepaymentAmount;

    SmeOperations(Config.Merchant merchant, ApiClient api, Prompt prompt) {
        super(merchant, api, prompt);
    }

    void customerBinding() {
        header("SME Customer Binding");
        String mobileNo = prompt.withDefault("Mobile No",
                firstNonNull(lastMobileNo, merchant.def("smeMobileNo"), merchant.def("mobileNo")));
        String nid = prompt.withDefault("NID",
                firstNonNull(lastNid, merchant.def("smeNid"), merchant.def("nid")));

        ObjectNode body = baseRequest("smeBindingServiceCode");
        body.put("mobileNo", mobileNo);
        body.put("nid", nid);

        HttpResponse<String> resp = send(BINDING_PATH, body);
        if (resp != null) {
            lastMobileNo = mobileNo;
            lastNid = nid;
            if (resp.statusCode() == 200) {
                lastBindingResponse = objectOrNull(resp.body());
            }
        }
    }

    /** Same payload as the Retail Credit Assessment, posted to the SME path. */
    void creditAssessment() {
        header("SME Credit Assessment");
        String accountNumber = prompt.withDefault("Account Number", defaultAccountNumber());

        ObjectNode body = baseRequest("smeAnswerServiceCode", "answerServiceCode");
        body.putObject("payload")
                .put("loanSegment", firstNonNull(merchant.def("smeLoanSegment"), merchant.def("loanSegment")))
                .put("accountNumber", accountNumber)
                .put("merchantCode", merchantCode())
                .set("answerCategories", merchant.answerCategories.deepCopy());
        putIfPresent(body, "clientCode", merchant.def("clientCode"));

        HttpResponse<String> resp = send(ANSWERS_PATH, body);
        if (resp != null) {
            lastAccountNumber = accountNumber;
            if (resp.statusCode() == 200) {
                lastAnswersResponse = objectOrNull(resp.body());
            }
        }
    }

    void assessmentStatus() {
        header("SME Credit Assessment Status");
        String accountNumber = prompt.withDefault("Account Number", defaultAccountNumber());
        String applicationNo = prompt.withDefault("Application No", defaultApplicationNo());

        ObjectNode body = baseRequest("smeAssessmentStatusServiceCode");
        body.put("accountNumber", accountNumber);
        body.put("applicationNo", applicationNo);

        if (send(ASSESSMENT_STATUS_PATH, body) != null) {
            lastAccountNumber = accountNumber;
            lastApplicationNo = applicationNo;
        }
    }

    void checkEligibility() {
        header("SME Check Eligibility");
        String accountNumber = prompt.withDefault("Account Number", defaultAccountNumber());

        ObjectNode body = baseRequest("smeEligibilityServiceCode");
        body.put("accountNumber", accountNumber);

        if (send(ELIGIBILITY_PATH, body) != null) {
            lastAccountNumber = accountNumber;
        }
    }

    /**
     * Pushes one invoice with one item. The user enters the amount and item description; the
     * quantity and unit price are picked by {@link #splitAmount} so that quantity x unit price = amount.
     */
    void pushInvoice() {
        header("SME Invoice Posting");
        BigDecimal defaultAmount = firstNonNull(lastInvoiceAmount, configAmount("smeInvoiceAmount", "10000"));

        String accountNumber = prompt.withDefault("Account Number", defaultAccountNumber());
        String invoiceNo = prompt.withDefault("Invoice No", newInvoiceNo());
        BigDecimal amount = parseAmount(prompt.withDefault("Amount", plain(defaultAmount)), defaultAmount);
        String description = prompt.withDefault("Item Description",
                firstNonNull(lastItemDescription, merchant.def("smeItemDescription"), "RICE-50KG"));
        String invoiceDate = LocalDate.now().toString();
        BigDecimal[] item = splitAmount(amount);
        System.out.println("Invoice Date: " + invoiceDate + ", Quantity: " + plain(item[0])
                + ", Unit Price: " + plain(item[1]));

        ObjectNode body = baseRequest("smeInvoiceServiceCode");
        body.put("accountNumber", accountNumber);
        ObjectNode invoice = body.putArray("invoices").addObject()
                .put("invoiceNo", invoiceNo)
                .put("invoiceDate", invoiceDate)
                .put("amount", amount);
        invoice.putArray("items").addObject()
                .put("description", description)
                .put("quantity", item[0])
                .put("unitPrice", item[1]);

        if (send(INVOICE_PUSH_PATH, body) != null) {
            lastAccountNumber = accountNumber;
            lastInvoiceNo = invoiceNo;
            lastInvoiceAmount = amount;
            lastItemDescription = description;
        }
    }

    /**
     * Picks an arbitrary {quantity, unitPrice} with quantity x unitPrice == amount exactly: a random
     * whole quantity from 2-50 whose unit price needs at most 2 decimals and is at least 1, else 1 x amount.
     */
    static BigDecimal[] splitAmount(BigDecimal amount) {
        BigDecimal cents = amount.movePointRight(2);
        List<Integer> candidates = new ArrayList<>();
        if (cents.signum() > 0 && cents.stripTrailingZeros().scale() <= 0) {
            for (int q = 2; q <= 50; q++) {
                BigDecimal qty = BigDecimal.valueOf(q);
                if (cents.remainder(qty).signum() == 0 && amount.compareTo(qty) >= 0) {
                    candidates.add(q);
                }
            }
        }
        if (candidates.isEmpty()) {
            return new BigDecimal[] {BigDecimal.ONE, normalize(amount)};
        }
        BigDecimal qty = BigDecimal.valueOf(
                candidates.get(ThreadLocalRandom.current().nextInt(candidates.size())));
        return new BigDecimal[] {qty, normalize(amount.divide(qty))};
    }

    void loanDetails() {
        header("SME Loan Details");
        String invoiceNumber = prompt.withDefault("Invoice Number",
                firstNonNull(lastInvoiceNo, merchant.def("smeInvoiceNumber")));

        ObjectNode body = baseRequest("smeLoanDetailsServiceCode");
        body.putObject("payload")
                .put("merchantCode", merchantCode())
                .put("invoiceNumber", invoiceNumber);

        HttpResponse<String> resp = send(LOAN_DETAILS_PATH, body);
        if (resp != null) {
            lastInvoiceNo = invoiceNumber;
            if (resp.statusCode() == 200) {
                lastLoanDetailsResponse = objectOrNull(resp.body());
            }
        }
    }

    void repayment() {
        header("SME Repayment");
        BigDecimal defaultAmount = firstNonNull(lastRepaymentAmount, configAmount("smeRepaymentAmount", "500"));

        String loanId = prompt.withDefault("Loan ID", defaultLoanId());
        BigDecimal amount = parseAmount(prompt.withDefault("Amount", plain(defaultAmount)), defaultAmount);

        ObjectNode body = baseRequest("smeRepaymentServiceCode");
        body.putObject("payload")
                .put("merchantCode", merchantCode())
                .put("loanId", loanId)
                .put("amount", amount);

        if (send(REPAYMENT_PATH, body) != null) {
            lastLoanId = loanId;
            lastRepaymentAmount = amount;
        }
    }

    /** A fresh invoice number per push, e.g. INV-20261206-7K2Q, so re-runs don't send duplicates. */
    private String newInvoiceNo() {
        String prefix = firstNonNull(merchant.def("smeInvoicePrefix"), "INV-");
        return prefix + LocalDate.now().toString().replace("-", "") + "-" + requestId("", 4);
    }

    private BigDecimal configAmount(String field, String fallback) {
        String raw = firstNonNull(merchant.def(field), fallback);
        return parseAmount(raw, new BigDecimal(fallback));
    }

    private String defaultApplicationNo() {
        String[] keys = {"applicationNo", "applicationNumber", "application_no"};
        return firstNonNull(
                ApiClient.firstText(lastAnswersResponse, keys),
                ApiClient.firstText(dataOf(lastAnswersResponse), keys),
                lastApplicationNo,
                merchant.def("smeApplicationNo"));
    }

    private String defaultLoanId() {
        String[] keys = {"loanId", "loanID", "loan_id"};
        return firstNonNull(
                lastLoanId,
                ApiClient.firstText(lastLoanDetailsResponse, keys),
                ApiClient.firstText(dataOf(lastLoanDetailsResponse), keys),
                merchant.def("smeLoanId"),
                merchant.def("loanId"));
    }

    private String defaultAccountNumber() {
        return firstNonNull(
                accountNumberOf(lastBindingResponse),
                lastAccountNumber,
                merchant.def("smeAccountNumber"),
                merchant.def("accountNumber"));
    }
}
