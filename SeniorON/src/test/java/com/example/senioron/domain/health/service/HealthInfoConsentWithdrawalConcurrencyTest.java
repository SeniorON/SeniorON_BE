package com.example.senioron.domain.health.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.senioron.domain.family.entity.Family;
import com.example.senioron.domain.family.repository.FamilyRepository;
import com.example.senioron.domain.hospital.entity.Hospital;
import com.example.senioron.domain.hospital.entity.HospitalReminderType;
import com.example.senioron.domain.hospital.repository.HospitalRepository;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.senior.repository.SeniorWithdrawalDataCleanupRepository;
import com.example.senioron.domain.senior.support.SeniorHealthInfoConsentValidator;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@DataJpaTest(showSql = false)
@Import({
        SeniorHealthInfoConsentValidator.class,
        HealthInfoDataCleanupService.class,
        SeniorWithdrawalDataCleanupRepository.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class HealthInfoConsentWithdrawalConcurrencyTest {

    @Autowired private UserRepository userRepository;
    @Autowired private FamilyRepository familyRepository;
    @Autowired private SeniorRepository seniorRepository;
    @Autowired private HospitalRepository hospitalRepository;
    @Autowired private SeniorHealthInfoConsentValidator healthInfoConsentValidator;
    @Autowired private HealthInfoDataCleanupService healthInfoDataCleanupService;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void withdrawalDeletesHealthDataWrittenByRequestThatLockedTheUserFirst() throws Exception {
        User parentUser = createSeniorAccountContext();
        CountDownLatch writeLockAcquired = new CountDownLatch(1);
        CountDownLatch allowWriteCommit = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        try {
            Future<?> write = executor.submit(() -> transaction.executeWithoutResult(status -> {
                User lockedParentUser = healthInfoConsentValidator.lockAndValidateForWrite(
                        parentUser.getUsersId()
                );
                writeLockAcquired.countDown();
                await(allowWriteCommit);
                hospitalRepository.saveAndFlush(hospital(lockedParentUser));
            }));
            assertThat(writeLockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> withdrawal = executor.submit(() -> withdrawHealthInfoConsent(parentUser.getUsersId()));

            assertThatThrownBy(() -> withdrawal.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            allowWriteCommit.countDown();
            write.get(5, TimeUnit.SECONDS);
            withdrawal.get(5, TimeUnit.SECONDS);

            assertThat(userRepository.findById(parentUser.getUsersId()))
                    .get()
                    .extracting(User::getHealthInfoAgreed)
                    .isEqualTo(false);
            assertThat(hospitalRepository.findAll()).isEmpty();
        } finally {
            allowWriteCommit.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void writeIsRejectedWhenWithdrawalLockedTheUserFirst() throws Exception {
        User parentUser = createSeniorAccountContext();
        hospitalRepository.saveAndFlush(hospital(parentUser));
        CountDownLatch withdrawalLockAcquired = new CountDownLatch(1);
        CountDownLatch allowWithdrawalCommit = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        try {
            Future<?> withdrawal = executor.submit(() -> transaction.executeWithoutResult(status -> {
                User lockedParentUser = userRepository.findByIdForUpdate(parentUser.getUsersId())
                        .orElseThrow();
                lockedParentUser.updateHealthInfoAgreement(false);
                healthInfoDataCleanupService.deleteForConsentWithdrawal(lockedParentUser);
                withdrawalLockAcquired.countDown();
                await(allowWithdrawalCommit);
            }));
            assertThat(withdrawalLockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> write = executor.submit(() -> transaction.executeWithoutResult(status -> {
                User lockedParentUser = healthInfoConsentValidator.lockAndValidateForWrite(
                        parentUser.getUsersId()
                );
                hospitalRepository.saveAndFlush(hospital(lockedParentUser));
            }));

            assertThatThrownBy(() -> write.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            allowWithdrawalCommit.countDown();
            withdrawal.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> write.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .satisfies(exception -> assertThat(exception.getCause())
                            .isInstanceOf(BusinessException.class)
                            .extracting(throwable -> ((BusinessException) throwable).getCode())
                            .isEqualTo(ErrorCode.HEALTH_INFO_CONSENT_REQUIRED));
            assertThat(hospitalRepository.findAll()).isEmpty();
        } finally {
            allowWithdrawalCommit.countDown();
            executor.shutdownNow();
        }
    }

    private void withdrawHealthInfoConsent(Long parentUserId) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            User lockedParentUser = userRepository.findByIdForUpdate(parentUserId)
                    .orElseThrow();
            lockedParentUser.updateHealthInfoAgreement(false);
            healthInfoDataCleanupService.deleteForConsentWithdrawal(lockedParentUser);
        });
    }

    private User createSeniorAccountContext() {
        String suffix = UUID.randomUUID().toString();
        User childUser = userRepository.saveAndFlush(User.builder()
                .loginId("health-child-" + suffix)
                .email("health-child-" + suffix + "@test.com")
                .name("자녀")
                .role(Role.CHILD)
                .build());
        User parentUser = userRepository.saveAndFlush(User.builder()
                .loginId("health-parent-" + suffix)
                .email("health-parent-" + suffix + "@test.com")
                .name("시니어")
                .role(Role.PARENT)
                .healthInfoAgreed(true)
                .build());
        Family family = familyRepository.saveAndFlush(Family.builder()
                .seniorCode("HEALTH-" + suffix)
                .build());
        seniorRepository.saveAndFlush(Senior.builder()
                .name("시니어")
                .birth(LocalDate.of(1950, 1, 1))
                .phoneNumber("01012345678")
                .family(family)
                .registeredBy(childUser)
                .parentUser(parentUser)
                .build());
        return parentUser;
    }

    private Hospital hospital(User parentUser) {
        return Hospital.builder()
                .user(parentUser)
                .hospitalName("테스트 병원")
                .department("내과")
                .scheduleDate(LocalDate.now().plusDays(1))
                .scheduleTime(LocalTime.of(10, 0))
                .reminderType(HospitalReminderType.NONE)
                .build();
    }

    private void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("동시성 테스트 대기 시간이 초과되었습니다.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("동시성 테스트 대기가 중단되었습니다.", exception);
        }
    }
}
