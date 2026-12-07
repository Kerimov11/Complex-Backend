// File: src/main/java/az/arena/icearena/service/impl/TicketServiceImpl.java
package az.arena.icearena.service.impl;

import az.arena.icearena.dto.TicketDto;
import az.arena.icearena.dto.TicketPurchaseRequest;
import az.arena.icearena.entity.Payment;
import az.arena.icearena.entity.PaymentStatus;
import az.arena.icearena.entity.Reservation;
import az.arena.icearena.entity.RoleName;
import az.arena.icearena.entity.Session;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.entity.Ticket;
import az.arena.icearena.entity.TicketType;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.mapper.TicketMapper;
import az.arena.icearena.repository.PaymentRepository;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SessionRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.repository.TicketRepository;
import az.arena.icearena.repository.UserRepository;
import az.arena.icearena.service.PaymentService;
import az.arena.icearena.service.RealtimeEventService;
import az.arena.icearena.service.RefundPolicy;
import az.arena.icearena.service.ReservationActivationService;
import az.arena.icearena.service.TicketService;
import az.arena.icearena.service.CustomerVerificationService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TicketServiceImpl implements TicketService {

    private final TicketRepository ticketRepository;
    private final SessionRepository sessionRepository;
    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final SkateRepository skateRepository;
    private final TicketMapper ticketMapper;
    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;
    private final CustomerVerificationService customerVerificationService;
    private final RealtimeEventService realtimeEventService;

    private static final BigDecimal BIG_TICKET_PRICE = new BigDecimal("25.00");
    private static final BigDecimal CHILD_TICKET_PRICE = new BigDecimal("15.00");

    @Override
    @Transactional
    public List<TicketDto> purchaseTickets(TicketPurchaseRequest request, String username) {
        // Seans sətri kilidlənir: eyni anda iki alış son yerləri ikiqat satmasın.
        Session session = sessionRepository.findByIdForUpdate(request.getSessionId())
                .orElseThrow(() -> new ResourceNotFoundException("Session not found with id: " + request.getSessionId()));

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        customerVerificationService.requireTicketPurchaseEligibility(user);

        if (Boolean.TRUE.equals(session.getBlocked())) {
            throw new BadRequestException("Bu seans hazırda bloklanıb.");
        }
        if (session.getAvailableTickets() != null) {
            if (session.getAvailableTickets() < request.getQuantity()) {
                throw new BadRequestException(
                        "Bu seansda kifayət qədər boş yer yoxdur. Qalıq: " + session.getAvailableTickets());
            }
            session.setAvailableTickets(session.getAvailableTickets() - request.getQuantity());
            sessionRepository.save(session);
        }

        BigDecimal price = request.getTicketType() == TicketType.BIG ? BIG_TICKET_PRICE : CHILD_TICKET_PRICE;
        List<TicketDto> ticketDtos = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        LocalTime entryTime = resolveEntryTime(session, now);
        int durationMinutes = 60;

        for (int i = 0; i < request.getQuantity(); i++) {
            String ticketCode = UUID.randomUUID().toString();
            String qrCode = "QR-" + UUID.randomUUID().toString();

            Ticket ticket = Ticket.builder()
                    .ticketCode(ticketCode)
                    .qrCode(qrCode)
                    .ticketType(request.getTicketType())
                    .price(price)
                    .purchaseDate(now)
                    .isUsed(false)
                    .durationMinutes(durationMinutes)
                    .entryTime(entryTime)
                    .customerName(fullName(user))
                    .user(user)
                    .session(session)
                    .build();

            Ticket savedTicket = ticketRepository.save(ticket);
            paymentService.createPaymentForTicket(savedTicket.getId(), price);
            ticketDtos.add(ticketMapper.toDto(savedTicket));
        }

        return ticketDtos;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TicketDto> getUserTickets(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        List<TicketDto> result = new ArrayList<>();
        result.addAll(ticketRepository.findByUserId(user.getId()).stream()
                .map(ticketMapper::toDto)
                .toList());
        result.addAll(reservationGroups(user.getId()));

        Comparator<TicketDto> newestFirst = Comparator.comparing(
                TicketDto::getPurchaseDate,
                Comparator.nullsLast(Comparator.reverseOrder()));
        result.sort(newestFirst);
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public TicketDto getMyTicketByCode(String username, String ticketCode) {
        String normalized = ticketCode == null ? "" : ticketCode.trim();
        return getUserTickets(username).stream()
                .filter(ticket -> normalized.equalsIgnoreCase(ticket.getTicketCode())
                        || normalized.equalsIgnoreCase(ticket.getQrCode()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Bilet tapılmadı: " + ticketCode));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TicketDto> getTicketsBySession(Long sessionId) {
        return ticketRepository.findBySessionId(sessionId).stream()
                .map(ticketMapper::toDto)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public TicketDto getTicketByCode(String ticketCode) {
        Ticket ticket = ticketRepository.findByTicketCode(ticketCode)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found with code: " + ticketCode));
        return ticketMapper.toDto(ticket);
    }

    @Override
    @Transactional
    public void validateTicket(String ticketCode) {
        Ticket ticket = ticketRepository.findByTicketCode(ticketCode)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found with code: " + ticketCode));
        if (ticket.getIsUsed()) {
            throw new BadRequestException("Ticket has already been used");
        }
        ticket.setIsUsed(true);
        ticketRepository.save(ticket);
    }

    @Override
    @Transactional
    public TicketDto returnSkates(String ticketCode, String username) {
        String normalized = ticketCode == null ? "" : ticketCode.trim();
        List<Reservation> reservations = reservationRepository.findByVoucherCodeIgnoreCase(normalized);
        if (reservations.isEmpty()) {
            throw new ResourceNotFoundException("Bilet tapılmadı: " + ticketCode);
        }

        Reservation first = reservations.get(0);
        LocalDateTime now = LocalDateTime.now();

        if (username != null) {
            User caller = userRepository.findByUsername(username).orElse(null);
            if (caller != null) {
                boolean isStaff = caller.getRoles() != null && caller.getRoles().stream()
                        .anyMatch(r -> r.getName() == RoleName.ROLE_ADMIN
                                || r.getName() == RoleName.ROLE_CASHIER
                                || r.getName() == RoleName.ROLE_COORDINATOR);
                if (!isStaff && first.getUser() != null && !caller.getId().equals(first.getUser().getId())) {
                    throw new BadRequestException("Bu bilet sizin hesabınıza aid deyil.");
                }
            }
        }

        if (reservations.stream().anyMatch(r -> r.getStatus() != Reservation.Status.CONFIRMED)) {
            throw new BadRequestException("Ləğv edilmiş və ya ödənişi tamamlanmamış bilet üzrə konki təhvil verilə bilməz.");
        }

        if (first.getCheckedInAt() == null) {
            throw new BadRequestException("Bilet turniketdə təsdiqlənməyib. Giriş qeydə alınmadan konki təhvil verilə bilməz.");
        }

        int durationMins = first.getDurationMinutes() != null ? first.getDurationMinutes() : 60;
        LocalDateTime checkedOutAt = first.getCheckedInAt().plusMinutes(durationMins);
        if (now.isBefore(checkedOutAt)) {
            long remainingMinutes = java.time.Duration.between(now, checkedOutAt).toMinutes() + 1;
            throw new BadRequestException("Sürüş müddətiniz hələ bitməyib (təxminən " + remainingMinutes + " dəqiqə qalıb). Konkini yalnız müddət bitdikdən sonra təhvil verə bilərsiniz.");
        }

        boolean alreadyReturned = reservations.stream().allMatch(r -> r.getSkateReturnedAt() != null);
        if (alreadyReturned) {
            throw new BadRequestException("Bu bilet üzrə konkilər artıq anbara təhvil verilib.");
        }

        boolean anyDeducted = reservations.stream()
                .anyMatch(r -> r.getSkateReturnedAt() == null && Boolean.TRUE.equals(r.getSkateStockDeducted()));
        if (!anyDeducted) {
            throw new BadRequestException("Bu bilet üzrə stokdan çıxılmış aktiv konki yoxdur.");
        }

        // Bilet qrupunda yalnız faktiki olaraq stokdan çıxılmış (skateStockDeducted == true) konkiləri anbara qaytarırıq
        for (Reservation reservation : reservations) {
            if (reservation.getSkateReturnedAt() == null
                    && Boolean.TRUE.equals(reservation.getSkateStockDeducted())) {
                if (reservation.getSkate() != null && reservation.getSkate().getId() != null) {
                    Skate skate = skateRepository.findByIdForUpdate(reservation.getSkate().getId())
                            .orElse(reservation.getSkate());
                    int avail = skate.getAvailableQuantity() == null ? 0 : skate.getAvailableQuantity();
                    int total = skate.getTotalQuantity() == null ? 0 : skate.getTotalQuantity();
                    int damaged = skate.getDamagedQuantity() == null ? 0 : skate.getDamagedQuantity();
                    int maxAvailable = Math.max(0, total - damaged);
                    skate.setAvailableQuantity(Math.min(maxAvailable, avail + 1));
                    skateRepository.save(skate);
                }
                reservation.setSkateReturnedAt(now);
                reservation.setSkateReturnedBy(username != null ? username : "CUSTOMER");
                reservation.setSkateStockDeducted(false);
                reservation.setTimerExpiresAt(null);
                reservationRepository.save(reservation);
            }
        }

        String ownerUsername = first.getUser() != null ? first.getUser().getUsername() : "";
        realtimeEventService.publish("SKATE_RETURNED", normalized, ownerUsername);
        return reservationGroupToDto(normalized, reservations);
    }

    /** Rezervasiya → onu əhatə edən ödəniş (SUCCESS/REFUNDED, sonra PENDING, sonra FAILED üstünlüklə). */
    private Map<Long, Payment> paymentsByReservation(Long userId) {
        Map<Long, Payment> result = new HashMap<>();
        for (Payment payment : paymentRepository.findByUserId(userId)) {
            String csv = payment.getReservationIds();
            if (csv == null || csv.isBlank()) {
                continue;
            }
            for (String part : csv.split(",")) {
                try {
                    result.merge(Long.parseLong(part.trim()), payment,
                            (a, b) -> paymentRank(b) > paymentRank(a) ? b : a);
                } catch (NumberFormatException ignored) {
                    // Natamam reference-i atırıq.
                }
            }
        }
        return result;
    }

    private int paymentRank(Payment payment) {
        return switch (payment.getStatus()) {
            case REFUNDED -> 4;
            case SUCCESS -> 3;
            case PENDING -> 2;
            case FAILED -> 1;
        };
    }

    private List<TicketDto> reservationGroups(Long userId) {
        Map<Long, Payment> paymentsByReservation = paymentsByReservation(userId);
        Map<String, List<Reservation>> groups = new LinkedHashMap<>();
        for (Reservation reservation : reservationRepository.findByUserId(userId)) {
            // Ödənişi tamamlanmamış (PENDING) sifarişlər "Biletlərim" bölməsinə düşməməlidir.
            if (reservation.getStatus() == Reservation.Status.PENDING) {
                continue;
            }
            String code = reservation.getVoucherCode();
            if (code == null || code.isBlank()) {
                code = "RES-" + reservation.getId();
            }
            groups.computeIfAbsent(code, key -> new ArrayList<>()).add(reservation);
        }
        return groups.entrySet().stream()
                .map(entry -> reservationGroupToDto(entry.getKey(), entry.getValue(), paymentsByReservation))
                .filter(dto -> !"PENDING".equals(dto.getStatus()))
                .toList();
    }

    private TicketDto reservationGroupToDto(String ticketCode, List<Reservation> reservations) {
        return reservationGroupToDto(ticketCode, reservations, Map.of());
    }

    private TicketDto reservationGroupToDto(String ticketCode,
                                            List<Reservation> reservations,
                                            Map<Long, Payment> paymentsByReservation) {
        reservations.sort(Comparator.comparing(Reservation::getId,
                Comparator.nullsLast(Comparator.naturalOrder())));
        Reservation first = reservations.get(0);
        Session session = first.getSession();
        LocalDateTime now = LocalDateTime.now();
        boolean past = session != null
                && session.getSessionDate() != null
                && session.getEndTime() != null
                && LocalDateTime.of(session.getSessionDate(), session.getEndTime()).isBefore(now);

        boolean allCancelled = reservations.stream()
                .allMatch(r -> r.getStatus() == Reservation.Status.CANCELLED);
        boolean anyPending = reservations.stream()
                .anyMatch(r -> r.getStatus() == Reservation.Status.PENDING);
        boolean allCheckedIn = reservations.stream().allMatch(r -> r.getCheckedInAt() != null);
        boolean allConfirmed = reservations.stream()
                .allMatch(r -> r.getStatus() == Reservation.Status.CONFIRMED);
        boolean anyCheckedIn = reservations.stream().anyMatch(r -> r.getCheckedInAt() != null);
        boolean anyHandedOut = reservations.stream().anyMatch(r -> r.getSkateHandedOutAt() != null);

        // Geri qaytarma məlumatı: sifarişin ödənişləri (bir kod qrupu adətən tək ödənişə bağlıdır).
        Map<Long, Payment> groupPayments = new LinkedHashMap<>();
        for (Reservation reservation : reservations) {
            Payment payment = paymentsByReservation.get(reservation.getId());
            if (payment != null) {
                groupPayments.put(payment.getId(), payment);
            }
        }
        boolean hasPayments = !groupPayments.isEmpty();
        boolean allPaymentsSuccess = hasPayments && groupPayments.values().stream()
                .allMatch(p -> p.getStatus() == PaymentStatus.SUCCESS);
        boolean allRefunded = hasPayments && groupPayments.values().stream()
                .allMatch(p -> p.getStatus() == PaymentStatus.REFUNDED);
        BigDecimal paidAmount = !hasPayments ? null : groupPayments.values().stream()
                .filter(p -> p.getStatus() == PaymentStatus.SUCCESS || p.getStatus() == PaymentStatus.REFUNDED)
                .map(Payment::getAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        LocalDateTime refundedAt = !allRefunded ? null : groupPayments.values().stream()
                .map(Payment::getRefundedAt)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);
        boolean canRefund = allPaymentsSuccess && allConfirmed
                && reservations.stream().allMatch(r -> RefundPolicy.withinWindow(r, now));
        LocalDateTime refundDeadline = canRefund ? RefundPolicy.deadline(reservations) : null;

        List<Reservation> active = reservations.stream()
                .filter(r -> Boolean.TRUE.equals(r.getSkateStockDeducted()))
                .filter(r -> r.getSkateHandedOutAt() == null)
                .filter(r -> r.getTimerExpiresAt() != null && r.getTimerExpiresAt().isAfter(now))
                .toList();
        boolean activeTimer = !active.isEmpty();
        LocalDateTime timerExpiresAt = active.stream()
                .map(Reservation::getTimerExpiresAt)
                .min(LocalDateTime::compareTo)
                .orElse(null);

        int activationCount = reservations.stream()
                .map(r -> r.getReservationExtensionCount() == null ? 0 : r.getReservationExtensionCount())
                .max(Integer::compareTo)
                .orElse(0);
        int remainingActivations = Math.max(0,
                ReservationActivationServiceImpl.MAX_ACTIVATION_ATTEMPTS - activationCount);

        String status;
        String statusLabel;
        if (allCancelled) {
            status = "CANCELLED";
            statusLabel = allRefunded ? "Geri qaytarılıb" : "Ləğv edilib";
        } else if (anyPending) {
            status = "PENDING";
            statusLabel = "Ödəniş gözləyir";
        } else if (allCheckedIn) {
            status = "USED";
            statusLabel = "İstifadə edilib";
        } else if (activeTimer) {
            status = "ACTIVE";
            statusLabel = "Konki rezervasiyası aktivdir";
        } else {
            status = "ACTIVE";
            statusLabel = "Aktiv";
        }

        String userReviewStatus = first.getUser() != null ? first.getUser().getIdentityReviewStatus() : null;
        String ticketReviewStatus = first.getReviewStatus();
        String effectiveReviewStatus;
        String effectiveRejectionReason = null;
        if ("REJECTED".equals(ticketReviewStatus)) {
            effectiveReviewStatus = "REJECTED";
            effectiveRejectionReason = first.getReviewReason();
        } else if ("REJECTED".equals(userReviewStatus)) {
            effectiveReviewStatus = "REJECTED";
            effectiveRejectionReason = first.getUser().getIdentityRejectionReason();
        } else if ("APPROVED".equals(ticketReviewStatus) || "APPROVED".equals(userReviewStatus)) {
            effectiveReviewStatus = "APPROVED";
        } else if ("PENDING_REVIEW".equals(ticketReviewStatus) || "PENDING_REVIEW".equals(userReviewStatus)) {
            effectiveReviewStatus = "PENDING_REVIEW";
        } else {
            effectiveReviewStatus = null;
        }
        boolean identityBlocked = "PENDING_REVIEW".equals(effectiveReviewStatus)
                || "REJECTED".equals(effectiveReviewStatus);

        boolean canActivate = allConfirmed
                && !anyCheckedIn
                && !anyHandedOut
                && !activeTimer
                && !identityBlocked
                && remainingActivations > 0;

        List<String> skateSizes = reservations.stream()
                .map(Reservation::getSkate)
                .filter(skate -> skate != null && skate.getSize() != null)
                .sorted(java.util.Comparator.comparing(Skate::getSize))
                .map(Skate::getDisplaySize)
                .toList();
        List<Long> reservationIds = reservations.stream()
                .map(Reservation::getId)
                .toList();
        LocalDateTime purchaseDate = reservations.stream()
                .map(Reservation::getCreatedAt)
                .filter(value -> value != null)
                .min(LocalDateTime::compareTo)
                .orElse(null);
        LocalDateTime checkedInAt = reservations.stream()
                .map(Reservation::getCheckedInAt)
                .filter(Objects::nonNull)
                .min(LocalDateTime::compareTo)
                .orElse(null);
        int durationMins = first.getDurationMinutes() != null ? first.getDurationMinutes() : 60;
        LocalDateTime checkedOutAt = checkedInAt != null ? checkedInAt.plusMinutes(durationMins) : null;
        String iceEntryTime = null;
        String iceExitTime = null;
        if (checkedInAt != null) {
            ZoneId serverZone = ZoneId.systemDefault();
            ZoneId bakuZone = ZoneId.of("Asia/Baku");
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("HH:mm");
            LocalDateTime bakuIn = checkedInAt.atZone(serverZone).withZoneSameInstant(bakuZone).toLocalDateTime();
            LocalDateTime bakuOut = bakuIn.plusMinutes(durationMins);
            iceEntryTime = bakuIn.toLocalTime().format(fmt);
            iceExitTime = bakuOut.toLocalTime().format(fmt);
        }

        boolean anyReturned = reservations.stream().anyMatch(r -> r.getSkateReturnedAt() != null);
        boolean anyStockDeducted = reservations.stream()
                .anyMatch(r -> Boolean.TRUE.equals(r.getSkateStockDeducted()) && r.getSkateReturnedAt() == null);
        LocalDateTime skateReturnedAt = reservations.stream()
                .map(Reservation::getSkateReturnedAt)
                .filter(Objects::nonNull)
                .min(LocalDateTime::compareTo)
                .orElse(null);
        boolean durationExpired = checkedInAt != null && !now.isBefore(checkedOutAt);
        boolean canReturnSkates = allConfirmed
                && checkedInAt != null
                && durationExpired
                && !anyReturned
                && anyStockDeducted;

        return TicketDto.builder()
                .id(first.getId())
                .ticketCode(ticketCode)
                .qrCode(ticketCode)
                .price(null)
                .purchaseDate(purchaseDate)
                .isUsed(allCheckedIn)
                .sessionId(session != null ? session.getId() : null)
                .username(first.getUser() != null ? first.getUser().getUsername() : null)
                .sessionDate(session != null ? session.getSessionDate() : null)
                .sessionStartTime(session != null ? session.getStartTime() : null)
                .sessionEndTime(session != null ? session.getEndTime() : null)
                .durationMinutes(first.getDurationMinutes())
                .status(status)
                .statusLabel(statusLabel)
                .source("BOOKING")
                .reservationIds(reservationIds)
                .skateSizes(skateSizes)
                .participantCount(reservations.size())
                .activationCount(activationCount)
                .maxActivations(ReservationActivationServiceImpl.MAX_ACTIVATION_ATTEMPTS)
                .remainingActivations(remainingActivations)
                .canActivate(canActivate)
                .reservationActive(activeTimer)
                .timerExpiresAt(timerExpiresAt)
                .timerRemainingSeconds(timerExpiresAt == null
                        ? null
                        : Math.max(0, Duration.between(now, timerExpiresAt).getSeconds()))
                .skateStockDeducted(anyStockDeducted)
                .skateHandedOut(anyHandedOut)
                .checkedInAt(checkedInAt)
                .checkedOutAt(checkedOutAt)
                .iceEntryTime(iceEntryTime)
                .iceExitTime(iceExitTime)
                .identityReviewStatus(effectiveReviewStatus)
                .identityRejectionReason(effectiveRejectionReason)
                .skateReturned(anyReturned)
                .skateReturnedAt(skateReturnedAt)
                .canReturnSkates(canReturnSkates)
                .canRefund(canRefund)
                .refundDeadline(refundDeadline)
                .paidAmount(paidAmount)
                .refunded(allRefunded)
                .refundedAt(refundedAt)
                .build();
    }

    private LocalTime resolveEntryTime(Session session, LocalDateTime now) {
        if (session == null || session.getStartTime() == null) {
            return now.toLocalTime();
        }
        if (session.getSessionDate() == null || !session.getSessionDate().equals(now.toLocalDate())) {
            return session.getStartTime();
        }
        LocalTime current = now.toLocalTime();
        if (current.isBefore(session.getStartTime())) {
            return session.getStartTime();
        }
        if (session.getEndTime() != null && current.isAfter(session.getEndTime())) {
            return session.getEndTime();
        }
        return current;
    }

    private String fullName(User user) {
        if (user == null) {
            return null;
        }
        String name = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        return name.isEmpty() ? user.getUsername() : name;
    }
}
