package az.arena.icearena.service.impl;

import az.arena.icearena.dto.SkateDto;
import az.arena.icearena.dto.admin.SkateStockRequest;
import az.arena.icearena.entity.Skate;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.exception.ResourceNotFoundException;
import az.arena.icearena.repository.ReservationRepository;
import az.arena.icearena.repository.SkateRepository;
import az.arena.icearena.service.AuditLogService;
import az.arena.icearena.service.ReservationActivationService;
import az.arena.icearena.service.SkateAdminService;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SkateAdminServiceImpl implements SkateAdminService {

    private final SkateRepository skateRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationActivationService reservationActivationService;
    private final AuditLogService auditLogService;

    @Override
    @Transactional
    public List<SkateDto> list() {
        reservationActivationService.expireStaleReservations();
        return skateRepository.findAll().stream()
                .sorted(Comparator.comparing(Skate::getSize))
                .map(this::toDto)
                .toList();
    }

    @Override
    @Transactional
    public SkateDto create(SkateStockRequest request) {
        if (request.getSize() == null || request.getSize() <= 0) {
            throw new BadRequestException("Konki ölçüsü düzgün deyil.");
        }
        if (skateRepository.findBySize(request.getSize()).isPresent()) {
            throw new BadRequestException("Bu ölçü artıq mövcuddur.");
        }
        int quantity = request.getQuantity() == null ? 0 : request.getQuantity();
        Skate skate = Skate.builder()
                .size(request.getSize())
                .totalQuantity(quantity)
                .availableQuantity(quantity)
                .damagedQuantity(0)
                .build();
        Skate saved = skateRepository.save(skate);
        auditLogService.record(null, "SKATE_CREATED", "SKATE", saved.getDisplaySize(),
                "Yeni konki ölçüsü əlavə edildi: razmer " + saved.getDisplaySize() + ", say " + quantity);
        return toDto(saved);
    }

    @Override
    @Transactional
    public SkateDto updateStock(Long id, SkateStockRequest request) {
        Skate skate = findSkate(id);

        if (request.getSize() != null && request.getSize() > 0 && !request.getSize().equals(skate.getSize())) {
            if (skateRepository.findBySize(request.getSize()).isPresent()) {
                throw new BadRequestException("Bu ölçü artıq mövcuddur: " + request.getSize());
            }
            skate.setSize(request.getSize());
        }

        int currentTotal = value(skate.getTotalQuantity());
        int currentAvailable = value(skate.getAvailableQuantity());
        int currentInUse = Math.max(0, currentTotal - currentAvailable);

        if (request.getTotalQuantity() != null) {
            int newTotal = Math.max(0, request.getTotalQuantity());
            skate.setTotalQuantity(newTotal);
            if (request.getAvailableQuantity() != null) {
                skate.setAvailableQuantity(Math.max(0, Math.min(newTotal, request.getAvailableQuantity())));
            } else {
                skate.setAvailableQuantity(Math.max(0, newTotal - currentInUse));
            }
        } else if (request.getQuantity() != null) {
            int newTotal = Math.max(0, request.getQuantity());
            skate.setTotalQuantity(newTotal);
            skate.setAvailableQuantity(Math.max(0, newTotal - currentInUse));
        } else if (request.getAvailableQuantity() != null) {
            skate.setAvailableQuantity(Math.max(0, request.getAvailableQuantity()));
        }

        if (request.getDamagedQuantity() != null) {
            skate.setDamagedQuantity(Math.max(0, request.getDamagedQuantity()));
        }

        Skate saved = skateRepository.save(skate);
        auditLogService.record(null, "SKATE_STOCK_UPDATED", "SKATE", saved.getDisplaySize(),
                "Konki stoku yeniləndi: razmer " + saved.getDisplaySize()
                        + ", ümumi=" + saved.getTotalQuantity()
                        + ", mövcud=" + saved.getAvailableQuantity()
                        + ", zədəli=" + saved.getDamagedQuantity());
        return toDto(saved);
    }

    @Override
    @Transactional
    public SkateDto restock(Long id, int quantity) {
        if (quantity <= 0) {
            throw new BadRequestException("Əlavə olunacaq say 0-dan böyük olmalıdır.");
        }
        Skate skate = findSkate(id);
        skate.setTotalQuantity(value(skate.getTotalQuantity()) + quantity);
        skate.setAvailableQuantity(value(skate.getAvailableQuantity()) + quantity);
        Skate saved = skateRepository.save(skate);
        auditLogService.record(null, "SKATE_RESTOCKED", "SKATE", saved.getDisplaySize(),
                "Anbara konki əlavə olundu: razmer " + saved.getDisplaySize() + ", +" + quantity + " cüt");
        return toDto(saved);
    }

    @Override
    @Transactional
    public SkateDto writeOff(Long id, int quantity) {
        if (quantity <= 0) {
            throw new BadRequestException("Silinəcək say 0-dan böyük olmalıdır.");
        }
        Skate skate = findSkate(id);
        int available = value(skate.getAvailableQuantity());
        int total = value(skate.getTotalQuantity());
        if (available < quantity) {
            throw new BadRequestException(
                    "Zədələnmiş inventar kimi silmək üçün boşda olan konki sayı kifayət etmir.");
        }
        if (total < quantity) {
            throw new BadRequestException("Ümumi inventar sayı kifayət etmir.");
        }
        skate.setAvailableQuantity(available - quantity);
        skate.setTotalQuantity(total - quantity);
        skate.setDamagedQuantity(value(skate.getDamagedQuantity()) + quantity);
        Skate saved = skateRepository.save(skate);
        auditLogService.record(null, "SKATE_DAMAGED_WRITEOFF", "SKATE", saved.getDisplaySize(),
                "Zədəli konki silindi: razmer " + saved.getDisplaySize() + ", -" + quantity + " cüt");
        return toDto(saved);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        Skate skate = findSkate(id);
        if (value(skate.getTotalQuantity()) > 0) {
            throw new BadRequestException(
                    "Stokda konki qalıb. Əvvəlcə zədəli kimi silin və ya sayı sıfıra endirin.");
        }
        if (reservationRepository.existsBySkateId(id)) {
            throw new BadRequestException(
                    "Bu ölçüyə bağlı rezervasiyalar var; inventar qeydini silmək mümkün deyil.");
        }
        skateRepository.delete(skate);
    }

    private Skate findSkate(Long id) {
        return skateRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Konki tapılmadı: " + id));
    }

    private SkateDto toDto(Skate skate) {
        return SkateDto.builder()
                .id(skate.getId())
                .size(skate.getDisplaySize())
                .sortKey(skate.getSize())
                .totalQuantity(value(skate.getTotalQuantity()))
                .availableQuantity(value(skate.getAvailableQuantity()))
                .damagedQuantity(value(skate.getDamagedQuantity()))
                .build();
    }

    private int value(Integer value) {
        return value == null ? 0 : value;
    }
}
