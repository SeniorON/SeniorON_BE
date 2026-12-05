package com.example.senioron.domain.health.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.BDDMockito.given;

import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.senior.repository.SeniorWithdrawalDataCleanupRepository;
import com.example.senioron.domain.user.entity.User;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class HealthInfoDataCleanupServiceTest {

    private final SeniorRepository seniors = mock(SeniorRepository.class);
    private final SeniorWithdrawalDataCleanupRepository cleanup =
            mock(SeniorWithdrawalDataCleanupRepository.class);
    private final HealthInfoDataCleanupService service = new HealthInfoDataCleanupService(seniors, cleanup);

    @Test
    void deletesDataUsingTheActualParentUserLinkedToTheSenior() {
        User consentOwner = User.builder().usersId(10L).build();
        Senior senior = Senior.builder().seniorId(20L).parentUser(consentOwner).build();
        given(seniors.findByParentUserForUpdate(consentOwner)).willReturn(Optional.of(senior));

        service.deleteForConsentWithdrawal(consentOwner);

        verify(cleanup).deleteHealthInfoData(consentOwner);
    }

    @Test
    void doesNotDeleteDataForAUserWithoutALinkedSenior() {
        User user = User.builder().usersId(10L).build();
        given(seniors.findByParentUserForUpdate(user)).willReturn(Optional.empty());

        service.deleteForConsentWithdrawal(user);

        verify(cleanup, never()).deleteHealthInfoData(user);
    }
}
