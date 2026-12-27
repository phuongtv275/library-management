package org.example.memberservice.controller;

import lombok.RequiredArgsConstructor;
import org.example.memberservice.dto.MemberEligibilityResponse;
import org.example.memberservice.service.MemberService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/internal/members")
@RequiredArgsConstructor
public class InternalMemberController {

    private final MemberService memberService;

    @GetMapping("/{memberId}/eligibility")
    public ResponseEntity<MemberEligibilityResponse> getEligibility(@PathVariable UUID memberId) {
        return ResponseEntity.ok(memberService.getEligibility(memberId));
    }
}
