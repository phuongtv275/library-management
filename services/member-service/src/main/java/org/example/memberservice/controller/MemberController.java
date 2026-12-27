package org.example.memberservice.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.memberservice.dto.CreateMemberRequest;
import org.example.memberservice.dto.MemberResponse;
import org.example.memberservice.dto.UpdateMemberStatusRequest;
import org.example.memberservice.service.MemberService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/members")
@RequiredArgsConstructor
public class MemberController {

    private final MemberService memberService;

    @PostMapping
    public ResponseEntity<MemberResponse> createMember(@Valid @RequestBody CreateMemberRequest request) {
        MemberResponse created = memberService.createMember(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/{memberId}/status")
    public ResponseEntity<MemberResponse> updateStatus(
            @PathVariable UUID memberId,
            @Valid @RequestBody UpdateMemberStatusRequest request
    ) {
        return ResponseEntity.ok(memberService.updateStatus(memberId, request.cardStatus()));
    }
}
