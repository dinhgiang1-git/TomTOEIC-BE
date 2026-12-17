package com.tomtoeic.billing;

import com.tomtoeic.billing.BillingModels.AdminGrantRequest;
import com.tomtoeic.billing.BillingModels.AdminGrantResponse;
import com.tomtoeic.billing.BillingModels.AdminGrowthAnalytics;
import com.tomtoeic.billing.BillingModels.AdminRevokeWalletResponse;
import com.tomtoeic.billing.BillingModels.BillingMeResponse;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/billing")
public class AdminBillingController {
    private final BillingService billing;

    public AdminBillingController(BillingService billing) {
        this.billing = billing;
    }

    @ModelAttribute
    void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PostMapping("/grant")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminGrantResponse grant(@Valid @RequestBody AdminGrantRequest request) {
        return billing.adminGrant(request);
    }

    @GetMapping("/analytics")
    public AdminGrowthAnalytics analytics(@RequestParam(defaultValue = "30") int days) {
        return billing.adminGrowthAnalytics(days);
    }

    @GetMapping("/users/{userId}")
    public BillingMeResponse inspectUser(@PathVariable String userId) {
        return billing.me(userId);
    }

    @PostMapping("/subscriptions/{id}/revoke")
    public AdminGrantResponse revokeSubscription(@PathVariable String id) {
        return billing.adminRevokeSubscription(id);
    }

    @PostMapping("/wallets/{id}/revoke")
    public AdminRevokeWalletResponse revokeWallet(@PathVariable String id) {
        return billing.adminRevokeWallet(id);
    }
}
