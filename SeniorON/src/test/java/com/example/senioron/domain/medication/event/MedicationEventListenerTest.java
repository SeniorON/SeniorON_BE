package com.example.senioron.domain.medication.event;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.event.util.FcmSender;
import com.example.senioron.domain.senior.support.SeniorHealthInfoConsentValidator;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

class MedicationEventListenerTest {

    private final DeviceRepository deviceRepository =
            org.mockito.Mockito.mock(DeviceRepository.class);
    private final FcmSender fcmSender =
            org.mockito.Mockito.mock(FcmSender.class);
    private final EntityManager entityManager =
            org.mockito.Mockito.mock(EntityManager.class);
    private final SeniorHealthInfoConsentValidator consentValidator =
            org.mockito.Mockito.mock(SeniorHealthInfoConsentValidator.class);
    private final MedicationEventListener listener =
            new MedicationEventListener(
                    deviceRepository,
                    fcmSender,
                    entityManager,
                    consentValidator
            );

    @Test
    void doesNotSendMedicationCheckedNotificationWhenConsentIsWithdrawn() {
        MedicationCheckedEvent event = new MedicationCheckedEvent(
                1L,
                "김시니어",
                10L,
                "혈압약"
        );

        given(consentValidator.isHealthInfoConsentGranted(1L))
                .willReturn(false);

        listener.handleMedicationChecked(event);

        verify(consentValidator).isHealthInfoConsentGranted(1L);
        verifyNoInteractions(entityManager, deviceRepository, fcmSender);
    }
}
