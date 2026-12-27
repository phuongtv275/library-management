package org.example.memberservice.service;

import org.example.memberservice.dto.CreateMemberRequest;
import org.example.memberservice.dto.MemberEligibilityResponse;
import org.example.memberservice.dto.MemberResponse;
import org.example.memberservice.entity.CardStatus;

import java.util.UUID;

public interface MemberService {

    MemberResponse createMember(CreateMemberRequest request);

    MemberResponse updateStatus(UUID memberId, CardStatus newStatus);

    MemberEligibilityResponse getEligibility(UUID memberId);
}
