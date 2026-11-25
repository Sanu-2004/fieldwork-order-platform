package dev.orderflow.order;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface Orders extends JpaRepository<CustomerOrder, UUID> {
    Page<CustomerOrder> findByUserId(UUID userId, Pageable page);

    Optional<CustomerOrder> findByIdAndUserId(UUID id, UUID userId);

    Optional<CustomerOrder> findByUserIdAndRequestKey(UUID userId, UUID requestKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from CustomerOrder o where o.id = :id")
    Optional<CustomerOrder> findForUpdate(@Param("id") UUID id);
}
