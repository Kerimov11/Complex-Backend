package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.User;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.UserRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/** Əl ilə yazılmış JPQL sorğularının real bazada (H2) düzgün işlədiyini yoxlayır. */
@SpringBootTest
@Transactional
class RepositoryQueriesTest {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PaymentRepository paymentRepository;

    @Test
    void phoneTailMatchesRegardlessOfFormattingAndCanExcludeSelf() {
        User user = saveUser("phone-a", "+994 (50) 123-45-67", "phone-a@example.com");

        assertTrue(userRepository.existsByPhoneTail("501234567", -1L));
        assertFalse(userRepository.existsByPhoneTail("501234567", user.getId()), "öz nömrəsi nəzərə alınmamalıdır");
        assertFalse(userRepository.existsByPhoneTail("509999999", -1L));
    }

    @Test
    void gmailUsersQueryFindsGmailAndGooglemailOnly() {
        saveUser("gm-1", null, "dotted.name+tag@Gmail.com");
        saveUser("gm-2", null, "other@googlemail.com");
        saveUser("gm-3", null, "someone@example.com");

        var emails = userRepository.findGmailUsers().stream().map(User::getEmail).toList();

        assertTrue(emails.contains("dotted.name+tag@Gmail.com"));
        assertTrue(emails.contains("other@googlemail.com"));
        assertFalse(emails.contains("someone@example.com"));
    }

    @Test
    void paymentByReservationIdMatchesWholeIdsOnly() {
        User user = saveUser("pay-owner", null, "pay-owner@example.com");
        Payment multi = savePayment(user, "12,13, 14", new BigDecimal("5.00"));
        savePayment(user, "112", new BigDecimal("7.00"));

        assertEquals(1, paymentRepository.findByReservationId("12").size());
        assertEquals(multi.getId(), paymentRepository.findByReservationId("12").get(0).getId());
        assertEquals(1, paymentRepository.findByReservationId("14").size(), "boşluqlu siyahı da tapılmalıdır");
        assertEquals(1, paymentRepository.findByReservationId("112").size());
        assertEquals(0, paymentRepository.findByReservationId("1").size(), "'1' nə 12-yə, nə 112-yə uyğun gəlməməlidir");
    }

    @Test
    void sumByStatusOnlyCountsMatchingPayments() {
        User user = saveUser("pay-sum", null, "pay-sum@example.com");
        BigDecimal before = paymentRepository.sumAmountByStatus(PaymentStatus.SUCCESS);
        Payment ok = savePayment(user, "900001", new BigDecimal("10.50"));
        ok.setStatus(PaymentStatus.SUCCESS);
        paymentRepository.saveAndFlush(ok);
        savePayment(user, "900002", new BigDecimal("99.00")); // PENDING — sayılmamalıdır

        assertEquals(0, before.add(new BigDecimal("10.50"))
                .compareTo(paymentRepository.sumAmountByStatus(PaymentStatus.SUCCESS)));
    }

    private User saveUser(String name, String phone, String email) {
        return userRepository.saveAndFlush(User.builder()
                .username(name + "-" + UUID.randomUUID().toString().substring(0, 6))
                .email(email)
                .password("x")
                .firstName("Test")
                .lastName("User")
                .phoneNumber(phone)
                .build());
    }

    private Payment savePayment(User user, String reservationIds, BigDecimal amount) {
        return paymentRepository.saveAndFlush(Payment.builder()
                .transactionId("TX-" + UUID.randomUUID())
                .amount(amount)
                .status(PaymentStatus.PENDING)
                .paymentDate(LocalDateTime.now())
                .reservationIds(reservationIds)
                .user(user)
                .build());
    }
}
