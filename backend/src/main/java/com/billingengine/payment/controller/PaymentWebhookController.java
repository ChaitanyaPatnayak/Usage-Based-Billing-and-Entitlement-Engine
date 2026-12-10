package com.billingengine.payment.controller;

import com.billingengine.common.api.ApiResponse;
import com.billingengine.payment.service.WebhookService;
import com.billingengine.payment.service.WebhookService.WebhookResult;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/webhooks/payments")
public class PaymentWebhookController {

    private final WebhookService webhookService;

    public PaymentWebhookController(WebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping("/razorpay")
    public ApiResponse<WebhookResult> handleRazorpay(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
            @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String eventId
    ) {
        return ApiResponse.ok(webhookService.handleRazorpayWebhook(rawBody, signature, eventId));
    }
}
