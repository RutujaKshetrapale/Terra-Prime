package com.acme.payments;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
@RequestMapping("/payments-portal")
public class PortalViewController {

    @GetMapping("/dashboard")
    public String renderHtmlDashboard() {
        return "payments/dashboard";
    }

    @GetMapping("/health")
    @ResponseBody
    public String healthJson() {
        return "{\"ok\":true}";
    }
}
