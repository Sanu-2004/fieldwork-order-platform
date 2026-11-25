package dev.orderflow.inventory;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface Products extends JpaRepository<Product, UUID> {
    @Query("""
            select p from Product p
            where (:status = 'ALL' or (:status = 'ACTIVE' and p.active = true)
                                  or (:status = 'INACTIVE' and p.active = false))
              and (:category = '' or p.category = :category)
              and (:inStock = false or p.available > 0)
              and (:search = '' or locate(lower(:search), lower(p.name)) > 0
                                or locate(lower(:search), lower(p.sku)) > 0)
            """)
    Page<Product> findCatalog(@Param("status") String status, @Param("category") String category,
                              @Param("search") String search, @Param("inStock") boolean inStock, Pageable page);

    Optional<Product> findByIdAndActiveTrue(UUID id);

    Optional<Product> findBySkuAndActiveTrue(String sku);

    List<Product> findByIdInAndActiveTrue(Collection<UUID> ids);

    List<Product> findBySkuInAndActiveTrue(Collection<String> skus);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id")
    Optional<Product> findForUpdate(@Param("id") UUID id);
}
