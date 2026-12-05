package com.example.senioron.domain.event.repository;

import com.example.senioron.domain.event.entity.Event;
import com.example.senioron.domain.event.entity.EventType;
import com.example.senioron.domain.senior.entity.Senior;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface EventRepository extends JpaRepository<Event, Long> {
    boolean existsBySenior(Senior senior);

    Optional<Event> findByTriggeredUser_UsersIdAndClientEventIdAndEventType(
            Long userId, String clientEventId, EventType eventType);

    @Modifying
    @Transactional
    @Query("""
            UPDATE Event e
            SET e.address = :address
            WHERE e.eventId = :eventId
              AND NOT EXISTS (
                  SELECT setting.seniorId
                  FROM SeniorPermissionSetting setting
                  WHERE setting.senior = e.senior
                    AND setting.locationEnabled = false
              )
            """)
    int updateAddressByEventIdWhenLocationSharingEnabled(
            @Param("eventId") Long eventId,
            @Param("address") String address
    );

    @Modifying
    @Transactional
    @Query("UPDATE Event e SET e.address = :address WHERE e.eventId = :eventId")
    int updateAddressByEventId(@Param("eventId") Long eventId, @Param("address") String address);

    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE Event e
            SET e.latitude = null,
                e.longitude = null,
                e.address = null
            WHERE e.senior = :senior
              AND e.eventType IN :eventTypes
            """)
    int clearLocationBySeniorAndEventTypes(
            @Param("senior") Senior senior,
            @Param("eventTypes") Collection<EventType> eventTypes
    );
}
