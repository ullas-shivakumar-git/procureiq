package com.ullas.procureiq.repo;

import com.ullas.procureiq.domain.PurchaseRequest;
import com.ullas.procureiq.domain.RequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface PurchaseRequestRepository extends JpaRepository<PurchaseRequest, Long> {

    /**
     * One SQL statement for the whole list. Without JOIN FETCH, touching request.getSelectedSupplier()
     * on each row of a LAZY association fires one extra SELECT per row (the N+1 problem).
     */
    @Query("select r from PurchaseRequest r left join fetch r.selectedSupplier order by r.createdAt desc, r.id desc")
    List<PurchaseRequest> findAllWithSupplier();

    @Query("select r from PurchaseRequest r left join fetch r.selectedSupplier where r.status = :status order by r.createdAt asc")
    List<PurchaseRequest> findByStatusWithSupplier(RequestStatus status);

    @Query("select r from PurchaseRequest r left join fetch r.selectedSupplier where r.id = :id")
    Optional<PurchaseRequest> findWithSupplierById(Long id);

    Optional<PurchaseRequest> findByIdempotencyKey(String idempotencyKey);

    @Query("select r.category as category, sum(r.totalAmount) as total, count(r) as count "
            + "from PurchaseRequest r where r.status <> com.ullas.procureiq.domain.RequestStatus.REJECTED "
            + "group by r.category")
    List<CategorySpend> spendByCategory();

    @Query("select r.status as status, count(r) as count from PurchaseRequest r group by r.status")
    List<StatusCount> countByStatus();
}
