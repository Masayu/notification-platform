package com.appfuxion.notify.campaign.infra;

import com.appfuxion.notify.campaign.domain.Campaign;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every lookup takes the tenant id, so a campaign of another tenant is simply not found. */
public interface CampaignRepository extends JpaRepository<Campaign, UUID>, JpaSpecificationExecutor<Campaign> {

    @Query("select c from Campaign c where c.id = :id and c.tenantId = :tenantId")
    Optional<Campaign> findOwned(@Param("id") UUID id, @Param("tenantId") String tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Campaign c where c.id = :id and c.tenantId = :tenantId")
    Optional<Campaign> findOwnedForUpdate(@Param("id") UUID id, @Param("tenantId") String tenantId);

    @Query("select c from Campaign c where c.tenantId = :tenantId and c.idempotencyKey = :key")
    Optional<Campaign> findByIdempotencyKey(@Param("tenantId") String tenantId, @Param("key") String key);

    @Query("select c from Campaign c where c.status = com.appfuxion.notify.campaign.domain.CampaignStatus.SCHEDULED "
            + "and c.ingested = true and c.scheduledAt <= :now")
    List<Campaign> findDueToStart(@Param("now") Instant now);

    @Query("select c from Campaign c where c.status = com.appfuxion.notify.campaign.domain.CampaignStatus.RUNNING "
            + "and c.ingested = true")
    List<Campaign> findRunning();
}
