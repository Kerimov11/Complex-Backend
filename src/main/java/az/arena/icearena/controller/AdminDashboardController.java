package az.arena.icearena.controller;

import az.arena.icearena.dto.admin.AdminDashboardDto;
import az.arena.icearena.dto.admin.RevenuePointDto;
import az.arena.icearena.dto.admin.SessionOccupancyDto;
import az.arena.icearena.dto.admin.StockAlertDto;
import az.arena.icearena.service.AdminDashboardService;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/dashboard")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminDashboardController {

    private final AdminDashboardService adminDashboardService;

    @GetMapping
    public ResponseEntity<AdminDashboardDto> dashboard(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(adminDashboardService.getDashboard(date));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate target = date != null ? date : LocalDate.now();
        AdminDashboardDto dto = adminDashboardService.getDashboard(target);

        StringBuilder sb = new StringBuilder();
        // UTF-8 BOM (Excel-də Azərbaycan hərflərinin düzgün açılması üçün)
        sb.append('\uFEFF');
        sb.append("Heydər Əliyev İdman və Konsert Kompleksi — Buz Arenası Hesabatı\n");
        sb.append("Hesabat tarixi;").append(dto.getSelectedDate()).append("\n\n");

        sb.append("Göstərici;Dəyər\n");
        sb.append("Seçilmiş günün gəliri (AZN);").append(val(dto.getTodayRevenue())).append("\n");
        sb.append("Onlayn gəlir (AZN);").append(val(dto.getTodayOnlineRevenue())).append("\n");
        sb.append("Kassa POS gəliri (AZN);").append(val(dto.getTodayPosRevenue())).append("\n");
        sb.append("Ümumi tarixçə gəliri (AZN);").append(val(dto.getTotalRevenue())).append("\n");
        sb.append("Günün uğurlu ödəniş sayı;").append(dto.getTodayTransactions()).append("\n");
        sb.append("Günün rezervasiya sayı;").append(dto.getTodayReservations()).append("\n");
        sb.append("Təsdiqlənmiş rezervasiyalar;").append(dto.getConfirmedReservations()).append("\n");
        sb.append("Turniketdən keçən biletlər;").append(dto.getCheckedInTickets()).append("\n");
        sb.append("Orta doluluq faizi (%);").append(String.format("%.1f", dto.getTodayOccupancyRate())).append("\n\n");

        sb.append("SEANSLAR ÜZRƏ DOLULUQ\n");
        sb.append("Seans ID;Başlama;Bitmə;Maksimum limit;Satılan;Qalan;Doluluq (%)\n");
        if (dto.getSessions() != null) {
            for (SessionOccupancyDto s : dto.getSessions()) {
                sb.append(s.getId()).append(';')
                        .append(s.getStartTime()).append(';')
                        .append(s.getEndTime()).append(';')
                        .append(s.getMaxTickets()).append(';')
                        .append(s.getOccupiedTickets()).append(';')
                        .append(s.getAvailableTickets()).append(';')
                        .append(String.format("%.1f", s.getOccupancyRate())).append('\n');
            }
        }
        sb.append("\nSON 7 GÜNÜN GƏLİR DİNAMİKASI\n");
        sb.append("Tarix;Məbləğ (AZN);Əməliyyat sayı\n");
        if (dto.getRevenueTrend() != null) {
            for (RevenuePointDto r : dto.getRevenueTrend()) {
                sb.append(r.getDate()).append(';')
                        .append(val(r.getAmount())).append(';')
                        .append(r.getTransactions()).append('\n');
            }
        }
        sb.append("\nKONKİ ANBARI XƏBƏRDARLIQLARI\n");
        sb.append("Ölçü;Mövcud;Ümumi;Zədəli\n");
        if (dto.getStockAlerts() != null) {
            for (StockAlertDto a : dto.getStockAlerts()) {
                sb.append(a.getSize()).append(';')
                        .append(a.getAvailableQuantity()).append(';')
                        .append(a.getTotalQuantity()).append(';')
                        .append(a.getDamagedQuantity()).append('\n');
            }
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String filename = "arena-hesabat-" + target + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    private String val(Object o) {
        return o == null ? "0.00" : o.toString();
    }
}
