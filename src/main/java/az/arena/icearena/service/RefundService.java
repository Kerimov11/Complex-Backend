package az.arena.icearena.service;

import az.arena.icearena.dto.RefundResultDto;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.SkateRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Müştərinin onlayn biletini (sifarişi) geri qaytarması.
 *
 * <p>Hələlik real ödəniş provayderi olmadığı üçün geri qaytarma ödənişin statusunu REFUNDED edir, bileti ləğv edir,
 * seans yerini və konki stokunu qaytarır. Provayder qoşulduqda pulun faktiki qaytarılması bu metodda ödəniş
 * statusu dəyişdirilməzdən əvvəl edilməlidir.
 *
 * <p>Vahid bütöv sifarişdir (bir ödəniş = bir "Biletlərim" kartı): qrupun bir üzvü artıq girişdən 10 dəqiqə
 * keçibsə, bütün sifariş geri qaytarıla bilməz.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundService {

    private final ReservationRepository reservationRepository;
    private final PaymentRepository paymentRepository;
    private final SessionRepository sessionRepository;
    private final SkateRepository skateRepository;
    private final AuditLogService auditLogService;
    private final EmailService emailService;
    private final RealtimeEventService realtimeEventService;

    @Transactional
    public RefundResultDto refund(String ticketCode, String username) {
        String code = ticketCode == null ? "" : ticketCode.trim();
        if (code.isEmpty()) {
            throw new BadRequestException("Bilet kodu tələb olunur.");
        }

        List<Reservation> group = findGroup(code);
        if (group.isEmpty()) {
            throw new ResourceNotFoundException("Bilet tapılmadı: " + ticketCode);
        }
        group.forEach(reservation -> ensureOwner(reservation, username));

        Map<Long, Payment> payments = new LinkedHashMap<>();
        for (Reservation reservation : group) {
            for (Payment payment : paymentRepository.findByReservationId(String.valueOf(reservation.getId()))) {
                payments.put(payment.getId(), payment);
            }
        }
        if (payments.isEmpty()) {
            throw new BadRequestException("Bu bilet üçün tamamlanmış ödəniş tapılmadı.");
        }
        if (payments.values().stream().allMatch(p -> p.getStatus() == PaymentStatus.REFUNDED)) {
            throw new BadRequestException("Bu biletin ödənişi artıq geri qaytarılıb.");
        }
        for (Payment payment : payments.values()) {
            if (payment.getUser() == null || !username.equals(payment.getUser().getUsername())) {
                throw new AccessDeniedException("Bu bilet sizə aid deyil.");
            }
            if (payment.getStatus() != PaymentStatus.SUCCESS) {
                throw new BadRequestException("Yalnız ödənişi tamamlanmış bilet geri qaytarıla bilər.");
            }
        }

        // Ödənişə daxil olan, lakin kod qrupundan kənarda qalan rezervasiyaları da əhatə edirik.
        Map<Long, Reservation> all = new LinkedHashMap<>();
        group.forEach(reservation -> all.put(reservation.getId(), reservation));
        for (Payment payment : payments.values()) {
            for (Long id : parseIds(payment.getReservationIds())) {
                if (!all.containsKey(id)) {
                    reservationRepository.findById(id).ifPresent(reservation -> {
                        ensureOwner(reservation, username);
                        all.put(id, reservation);
                    });
                }
            }
        }
        List<Reservation> active = all.values().stream()
                .filter(reservation -> reservation.getStatus() != Reservation.Status.CANCELLED)
                .toList();
        if (active.isEmpty()) {
            throw new BadRequestException("Bu bilet artıq ləğv edilib.");
        }

        LocalDateTime now = LocalDateTime.now();
        for (Reservation reservation : active) {
            if (reservation.getStatus() != Reservation.Status.CONFIRMED) {
                throw new BadRequestException("Ödənişi tamamlanmamış bilet geri qaytarıla bilməz.");
            }
            if (!RefundPolicy.withinWindow(reservation, now)) {
                throw new BadRequestException("Buza girişdən " + RefundPolicy.WINDOW_AFTER_ENTRY_MINUTES
                        + " dəqiqə keçdiyi üçün bu bileti geri qaytarmaq mümkün deyil.");
            }
        }

        // Yalnız doğrulama keçəndən sonra dəyişiklik edilir. Kilid sırası mövcud ləğv axınları ilə eynidir:
        // əvvəlcə konki (id sırası ilə), sonra seans.
        Map<Long, Integer> skateRestore = new TreeMap<>();
        Map<Long, Integer> sessionRestore = new TreeMap<>();
        for (Reservation reservation : active) {
            boolean holdsStock = Boolean.TRUE.equals(reservation.getSkateStockDeducted())
                    && reservation.getSkateReturnedAt() == null;
            if (holdsStock && reservation.getSkate() != null && reservation.getSkate().getId() != null) {
                skateRestore.merge(reservation.getSkate().getId(), 1, Integer::sum);
            }
            if (reservation.getSkateHandedOutAt() != null && reservation.getSkateReturnedAt() == null) {
                reservation.setSkateReturnedAt(now);
                reservation.setSkateReturnedBy("REFUND");
            }
            if (reservation.getSession() != null && reservation.getSession().getId() != null) {
                sessionRestore.merge(reservation.getSession().getId(), 1, Integer::sum);
            }
            reservation.setStatus(Reservation.Status.CANCELLED);
            reservation.setSkateStockDeducted(false);
            reservation.setTimerExpiresAt(null);
            reservation.setSkateReservedAt(null);
            reservation.setSkateReservedBy(null);
            reservationRepository.save(reservation);
        }
        skateRestore.forEach(this::restoreSkateStock);
        sessionRestore.forEach(this::restoreSessionCapacity);

        BigDecimal refunded = BigDecimal.ZERO;
        for (Payment payment : payments.values()) {
            payment.setStatus(PaymentStatus.REFUNDED);
            payment.setRefundedAt(now);
            paymentRepository.save(payment);
            if (payment.getAmount() != null) {
                refunded = refunded.add(payment.getAmount());
            }
        }

        User owner = group.get(0).getUser();
        String ownerUsername = owner != null ? owner.getUsername() : username;
        auditLogService.record(username, "TICKET_REFUNDED", "TICKET", code,
                "Müştəri bileti geri qaytardı (@" + ownerUsername + "): " + refunded.toPlainString()
                        + " AZN, " + active.size() + " nəfər");
        if (owner != null && owner.getEmail() != null) {
            String fullName = ((owner.getFirstName() == null ? "" : owner.getFirstName()) + " "
                    + (owner.getLastName() == null ? "" : owner.getLastName())).trim();
            emailService.sendRefundConfirmation(owner.getEmail(),
                    fullName.isEmpty() ? ownerUsername : fullName, code, refunded.toPlainString() + " AZN");
        }
        realtimeEventService.publish("TICKET_REFUNDED", code, ownerUsername);

        return RefundResultDto.builder()
                .ticketCode(code)
                .refundedAmount(refunded)
                .cancelledParticipants(active.size())
                .refundedAt(now)
                .message("Bilet ləğv edildi və " + refunded.toPlainString() + " AZN ödəniş geri qaytarıldı.")
                .build();
    }

    private void restoreSkateStock(Long skateId, int count) {
        skateRepository.findByIdForUpdate(skateId).ifPresent(skate -> {
            int total = skate.getTotalQuantity() == null ? Integer.MAX_VALUE : skate.getTotalQuantity();
            int damaged = skate.getDamagedQuantity() == null ? 0 : skate.getDamagedQuantity();
            int maxAvailable = total == Integer.MAX_VALUE ? Integer.MAX_VALUE : Math.max(0, total - damaged);
            int available = skate.getAvailableQuantity() == null ? 0 : skate.getAvailableQuantity();
            skate.setAvailableQuantity((int) Math.min((long) maxAvailable, (long) available + count));
            skateRepository.save(skate);
        });
    }

    private void restoreSessionCapacity(Long sessionId, int count) {
        sessionRepository.findByIdForUpdate(sessionId).ifPresent((Session session) -> {
            int max = session.getMaxTicketLimit() == null ? Integer.MAX_VALUE : session.getMaxTicketLimit();
            int available = session.getAvailableTickets() == null ? 0 : session.getAvailableTickets();
            session.setAvailableTickets((int) Math.min((long) max, (long) available + count));
            sessionRepository.save(session);
        });
    }

    /** Bilet kodu ilə qrup; kodu olmayan köhnə rezervasiyalar üçün "RES-{id}". Sətirlər kilidlənir. */
    private List<Reservation> findGroup(String code) {
        List<Reservation> list = reservationRepository.findByVoucherCodeIgnoreCaseForUpdate(code);
        if (!list.isEmpty() || !code.regionMatches(true, 0, "RES-", 0, 4)) {
            return list;
        }
        try {
            long id = Long.parseLong(code.substring(4).trim());
            return reservationRepository.findById(id)
                    .filter(r -> r.getVoucherCode() == null || r.getVoucherCode().isBlank())
                    .map(List::of)
                    .orElseGet(List::of);
        } catch (NumberFormatException ex) {
            return List.of();
        }
    }

    private void ensureOwner(Reservation reservation, String username) {
        if (reservation.getUser() == null || !reservation.getUser().getUsername().equals(username)) {
            throw new AccessDeniedException("Bu bilet sizə aid deyil.");
        }
    }

    private List<Long> parseIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : csv.split(",")) {
            try {
                ids.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // Natamam reference-i atırıq.
            }
        }
        return ids;
    }
}
