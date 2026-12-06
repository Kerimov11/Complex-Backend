// File: src/main/java/az/arena/icearena/repository/UserRepository.java
package az.arena.icearena.repository;

import az.arena.icearena.entity.User;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    Optional<User> findFirstByEmailIgnoreCase(String email);

    Boolean existsByUsername(String username);

    Boolean existsByEmail(String email);

    Boolean existsByEmailIgnoreCase(String email);

    Boolean existsByPhoneNumber(String phoneNumber);

    List<User> findByPhoneNumberIsNotNull();

    /**
     * Telefon nömrəsi (boşluq, "+", "-", mötərizə nəzərə alınmadan) son 9 rəqəmə görə başqa istifadəçidə varmı?
     * Bütün istifadəçiləri yaddaşa yükləməyin əvəzinə bazada yoxlayır.
     */
    @Query("select count(u) > 0 from User u where u.id <> :excludeId and u.phoneNumber is not null "
            + "and right(replace(replace(replace(replace(replace(u.phoneNumber, ' ', ''), '-', ''), '+', ''), "
            + "'(', ''), ')', ''), 9) = :tail")
    boolean existsByPhoneTail(@Param("tail") String tail, @Param("excludeId") Long excludeId);

    @Query("select u from User u where lower(u.email) like '%@gmail.com' or lower(u.email) like '%@googlemail.com'")
    List<User> findGmailUsers();

    List<User> findByIdentityReviewStatusOrderByIdentityConfirmedAtDesc(String identityReviewStatus);

    List<User> findByIdentityReviewStatusIsNotNullOrderByIdentityConfirmedAtDesc();
}
