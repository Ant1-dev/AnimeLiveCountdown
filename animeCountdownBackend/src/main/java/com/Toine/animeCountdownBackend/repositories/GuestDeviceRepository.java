package com.Toine.animeCountdownBackend.repositories;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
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
}
