package az.arena.icearena.service;

import az.arena.icearena.entity.Reservation;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;

/**
 * Onlayn bileti geri qaytarma qaydası: müştəri bileti istənilən vaxt geri qaytara bilər,
 * yalnız buza (turniketdən) girişdən {@value #WINDOW_AFTER_ENTRY_MINUTES} dəqiqə keçdikdən sonra bu mümkün deyil.
 * Həm {@link RefundService}, həm də "Biletlərim" cavabındakı {@code canRefund} eyni qaydadan istifadə edir.
 */
public final class RefundPolicy {

    public static final int WINDOW_AFTER_ENTRY_MINUTES = 10;

    private RefundPolicy() {
    }

    /** Rezervasiya hələ buza girməyibsə və ya girişdən 10 dəqiqədən çox keçməyibsə true. */
    public static boolean withinWindow(Reservation reservation, LocalDateTime now) {
        LocalDateTime checkedInAt = reservation.getCheckedInAt();
        return checkedInAt == null || !now.isAfter(checkedInAt.plusMinutes(WINDOW_AFTER_ENTRY_MINUTES));
    }

    /** Girişi olan rezervasiyalar üçün geri qaytarmanın bitəcəyi ən erkən an; giriş yoxdursa null. */
    public static LocalDateTime deadline(Collection<Reservation> reservations) {
        return reservations.stream()
                .map(Reservation::getCheckedInAt)
                .filter(Objects::nonNull)
                .map(checkedIn -> checkedIn.plusMinutes(WINDOW_AFTER_ENTRY_MINUTES))
                .min(Comparator.naturalOrder())
                .orElse(null);
    }
}
