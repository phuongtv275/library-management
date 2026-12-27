package org.example.memberservice.service;

import org.example.memberservice.dto.CreateMemberRequest;
import org.example.memberservice.dto.MemberEligibilityResponse;
import org.example.memberservice.dto.MemberResponse;
import org.example.memberservice.entity.CardStatus;
import org.example.memberservice.entity.Member;
import org.example.memberservice.repository.MemberRepository;
import org.example.memberservice.service.impl.MemberServiceImpl;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T08:00:00Z");

    @Mock
    private MemberRepository memberRepository;

    private MemberService memberService;

    @BeforeEach
    void setUp() {
        memberService = new MemberServiceImpl(memberRepository, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    void createMemberUsesDefaultMaxLoansAndActiveStatus() {
        CreateMemberRequest request = new CreateMemberRequest(" MEM-010 ", " Test User ", " TEST@LIBRARY.LOCAL ", null);
        when(memberRepository.existsByMemberCodeIgnoreCase("MEM-010")).thenReturn(false);
        when(memberRepository.existsByEmailIgnoreCase("test@library.local")).thenReturn(false);
        when(memberRepository.saveAndFlush(any(Member.class))).thenAnswer(inv -> inv.getArgument(0));

        MemberResponse response = memberService.createMember(request);

        assertThat(response.id()).isNotNull();
        assertThat(response.memberCode()).isEqualTo("MEM-010");
        assertThat(response.email()).isEqualTo("test@library.local");
        assertThat(response.cardStatus()).isEqualTo(CardStatus.ACTIVE);
        assertThat(response.maxActiveLoans()).isEqualTo(5);
        assertThat(response.createdAt()).isEqualTo(FIXED_NOW);
    }

    @Test
    void createMemberRejectsDuplicateCodeAndEmail() {
        CreateMemberRequest request = new CreateMemberRequest("MEM-001", "User", "u@library.local", 3);
        when(memberRepository.existsByMemberCodeIgnoreCase("MEM-001")).thenReturn(true);

        assertThatThrownBy(() -> memberService.createMember(request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.DUPLICATE_RESOURCE);

        when(memberRepository.existsByMemberCodeIgnoreCase("MEM-001")).thenReturn(false);
        when(memberRepository.existsByEmailIgnoreCase("u@library.local")).thenReturn(true);

        assertThatThrownBy(() -> memberService.createMember(request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.DUPLICATE_RESOURCE);
    }

    @Test
    void updateStatusUpdatesCardOrThrowsNotFound() {
        UUID id = UUID.randomUUID();
        Member member = sampleMember(id, CardStatus.ACTIVE);
        when(memberRepository.findById(id)).thenReturn(Optional.of(member));
        when(memberRepository.saveAndFlush(any(Member.class))).thenAnswer(inv -> inv.getArgument(0));

        MemberResponse updated = memberService.updateStatus(id, CardStatus.SUSPENDED);
        assertThat(updated.cardStatus()).isEqualTo(CardStatus.SUSPENDED);

        UUID missing = UUID.randomUUID();
        when(memberRepository.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> memberService.updateStatus(missing, CardStatus.EXPIRED))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void getEligibilityReflectsCardStatus() {
        UUID activeId = UUID.randomUUID();
        UUID suspendedId = UUID.randomUUID();
        UUID expiredId = UUID.randomUUID();
        when(memberRepository.findById(activeId)).thenReturn(Optional.of(sampleMember(activeId, CardStatus.ACTIVE)));
        when(memberRepository.findById(suspendedId)).thenReturn(Optional.of(sampleMember(suspendedId, CardStatus.SUSPENDED)));
        when(memberRepository.findById(expiredId)).thenReturn(Optional.of(sampleMember(expiredId, CardStatus.EXPIRED)));

        MemberEligibilityResponse active = memberService.getEligibility(activeId);
        assertThat(active.eligible()).isTrue();
        assertThat(active.maxActiveLoans()).isEqualTo(5);

        assertThat(memberService.getEligibility(suspendedId).eligible()).isFalse();
        assertThat(memberService.getEligibility(expiredId).eligible()).isFalse();
    }

    private Member sampleMember(UUID id, CardStatus status) {
        return Member.builder()
                .id(id)
                .memberCode("MEM-001")
                .fullName("Nguyễn Văn A")
                .email("a@library.local")
                .cardStatus(status)
                .maxActiveLoans(5)
                .createdAt(FIXED_NOW)
                .build();
    }
}
