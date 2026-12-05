package com.example.senioron.domain.health.service;

import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.senior.repository.SeniorWithdrawalDataCleanupRepository;
import com.example.senioron.domain.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class HealthInfoDataCleanupService {

    private final SeniorRepository seniorRepository;
    private final SeniorWithdrawalDataCleanupRepository cleanupRepository;

    /**
     * 건강정보는 Senior 자체가 아니라 Senior.parentUser가 가리키는 실제 시니어 계정에 저장된다.
     * 따라서 해당 연결이 있는 계정의 데이터만 삭제한다.
     */
    public void deleteForConsentWithdrawal(User user) {
        seniorRepository.findByParentUserForUpdate(user)
                .ifPresent(senior -> cleanupRepository.deleteHealthInfoData(senior.getParentUser()));
    }
}
