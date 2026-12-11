package com.Toine.animeCountdownBackend.repositories;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestReminderEntity;
import com.Toine.animeCountdownBackend.services.notifications.ReminderCandidate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Reminders on devices without an account. The candidate queries mirror ReminderRepository's and
 * return ReminderCandidate with the device id in the userId slot (push on, Discord off). There is
 * no "still follows" check: guest follows live in the browser, not on the server.
 */
@Repository
public interface GuestReminderRepository extends JpaRepository<GuestReminderEntity, Long> {

    List<GuestReminderEntity> findByDevice_IdOrderByCreatedAtDesc(Long deviceId);

    Optional<GuestReminderEntity> findByDevice_IdAndMediaId(Long deviceId, Long mediaId);

    long countByDevice_Id(Long deviceId);

    @Modifying
    @Transactional
    @Query("DELETE FROM GuestReminderEntity r WHERE r.device.id = :deviceId AND r.mediaId = :mediaId")
    int deleteByDeviceAndMedia(@Param("deviceId") Long deviceId, @Param("mediaId") Long mediaId);

    @Query("""
            SELECT new com.Toine.animeCountdownBackend.services.notifications.ReminderCandidate(
                r.device.id, r.mediaId, r.leadMinutes, true, false,
                m.next_Airing_At, m.next_Airing_Episode, m.title_English, m.title_Romaji, m.cover_Image_Url)
            FROM GuestReminderEntity r JOIN MediaEntity m ON m.id = r.mediaId
            WHERE r.releaseType = 'JAPAN'
              AND m.next_Airing_At > :from AND m.next_Airing_At <= :to
              AND m.next_Airing_Episode IS NOT NULL
            """)
    List<ReminderCandidate> findCandidates(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            SELECT new com.Toine.animeCountdownBackend.services.notifications.ReminderCandidate(
                r.device.id, r.mediaId, r.leadMinutes, true, false,
                rt.releaseAt, rt.delayedUntil, rt.episode, m.title_English, m.title_Romaji, m.cover_Image_Url,
                r.releaseType, rt.streamsJson)
            FROM GuestReminderEntity r
              JOIN ReleaseTimeEntity rt ON rt.mediaId = r.mediaId AND rt.airType = r.releaseType
              JOIN MediaEntity m ON m.id = r.mediaId
            WHERE r.releaseType IN ('SUB', 'DUB')
              AND ((rt.releaseAt > :from AND rt.releaseAt <= :to)
                   OR (rt.delayedUntil > :from AND rt.delayedUntil <= :to))
            """)
    List<ReminderCandidate> findReleaseCandidates(@Param("from") Instant from, @Param("to") Instant to);
}
