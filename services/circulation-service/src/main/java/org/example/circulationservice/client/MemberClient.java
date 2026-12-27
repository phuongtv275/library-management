package org.example.circulationservice.client;

import org.example.circulationservice.client.dto.MemberEligibilityClientResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@FeignClient(
        name = "member-service",
        url = "${clients.member-service.base-url:http://member-service:8082}"
)
public interface MemberClient {

    @GetMapping("/internal/members/{memberId}/eligibility")
    MemberEligibilityClientResponse getEligibility(@PathVariable("memberId") UUID memberId);
}
