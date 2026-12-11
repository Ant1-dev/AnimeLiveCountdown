package com.Toine.animeCountdownBackend.repositories;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface GuestDeviceRepository extends JpaRepository<GuestDeviceEntity, Long> {

    Optional<GuestDeviceEntity> findByTokenHash(String tokenHash);

    Optional<GuestDeviceEntity> findByEndpoint(String endpoint);

    @Modifying
    @Transactional
    @Query("DELETE FROM GuestDeviceEntity d WHERE d.endpoint = :endpoint")
    int deleteByEndpoint(@Param("endpoint") String endpoint);

    @Modifying
    @Transactional
    @Query("DELETE FROM GuestDeviceEntity d WHERE d.expirationTime IS NOT NULL AND d.expirationTime < :now")
    int deleteExpired(@Param("now") Instant now);

    /** The device, row-locked until the transaction ends, so two claims of one device run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM GuestDeviceEntity d WHERE d.id = :id")
    Optional<GuestDeviceEntity> lockById(@Param("id") Long id);

    /** Devices with no successful push, API call or registration since {@code before}. */
    @Modifying
    @Transactional
    @Query(value = """
            DELETE FROM guest_device
            WHERE GREATEST(created_at, COALESCE(last_seen_at, created_at), COALESCE(last_success_at, created_at)) < :before
            """, nativeQuery = true)
    int deleteInactive(@Param("before") Instant before);
}
