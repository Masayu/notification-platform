package com.appfuxion.notify.delivery.infra;

import com.appfuxion.notify.delivery.domain.NotificationJob;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationJobRepository extends JpaRepository<NotificationJob, UUID> {
}
