package az.arena.icearena.repository;

import az.arena.icearena.entity.PromoCode;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PromoCodeRepository extends JpaRepository<PromoCode, Long> {

    Optional<PromoCode> findByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCase(String code);

    /** Ödəniş yaradılarkən eyni promo kodun limitinin paralel aşılmaması üçün sətri kilidləyir. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PromoCode p where upper(p.code) = upper(:code)")
    Optional<PromoCode> findByCodeForUpdate(@Param("code") String code);
}
