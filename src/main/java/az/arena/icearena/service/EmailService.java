package az.arena.icearena.service;

import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Şifrə bərpası, bilet alışı və kassir təsdiqi üçün HTML e-poçt xidməti.
 * SMTP məlumatları (MAIL_USERNAME / MAIL_PASSWORD) verildikdə real e-poçt göndərir,
 * verilmədikdə isə təhlükəsiz şəkildə log-a qeyd edir və əməliyyatı bloklamır.
 */
@Service
@Slf4j
public class EmailService {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String smtpUsername;

    @Value("${app.mail.from:noreply@icearena.az}")
    private String fromAddress;

    public EmailService(@Autowired(required = false) JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    public boolean isSmtpConfigured() {
        return mailSender != null && smtpUsername != null && !smtpUsername.isBlank();
    }

    @Async
    public void sendPasswordResetCode(String toEmail, String fullName, String code) {
        if (toEmail == null || toEmail.isBlank()) {
            return;
        }
        String subject = "HƏİKK Buz Arenası — Şifrə bərpa kodu: " + code;
        String html = buildCardHtml(
                "Şifrənin bərpası",
                "Hörmətli <b>" + escape(fullName) + "</b>,",
                "Hesabınızın şifrəsini yeniləmək üçün təsdiq kodunuz aşağıdakı kimidir (10 dəqiqə ərzində etibarlıdır):",
                "<div style='font-size:28px;font-weight:800;letter-spacing:6px;color:#38bdf8;background:#0f172a;padding:14px 24px;border-radius:12px;display:inline-block;margin:12px 0;'>"
                        + escape(code) + "</div>",
                "Əgər bu sorğunu siz göndərməmisinizsə, bu məktubu nəzərə almayın."
        );
        sendHtml(toEmail, subject, html);
    }

    @Async
    public void sendTicketPurchaseConfirmation(String toEmail,
                                               String fullName,
                                               String ticketCode,
                                               String sessionDate,
                                               int participantCount,
                                               String amountText) {
        if (toEmail == null || toEmail.isBlank()) {
            return;
        }
        String subject = "HƏİKK Buz Arenası — Biletiniz rəsmiləşdirildi (" + ticketCode + ")";
        String details = "<div style='background:#0f172a;padding:16px;border-radius:12px;margin:12px 0;color:#e2e8f0;font-size:14px;line-height:1.7;'>"
                + "<div><b>Bilet / QR Kodu:</b> <span style='color:#38bdf8;font-family:monospace;font-size:16px;'>" + escape(ticketCode) + "</span></div>"
                + "<div><b>Seans tarixi:</b> " + escape(sessionDate) + "</div>"
                + "<div><b>İştirakçı sayı:</b> " + participantCount + " nəfər</div>"
                + "<div><b>Ödənilən məbləğ:</b> " + escape(amountText) + "</div>"
                + "</div>";
        String html = buildCardHtml(
                "Bilet alışı təsdiqləndi",
                "Hörmətli <b>" + escape(fullName) + "</b>,",
                "Onlayn bilet ödənişiniz uğurla tamamlandı. Bilet məlumatlarınız:",
                details,
                "Şəxsi kabinetdə «Biletlərim» bölməsindən QR biletinizi yükləyə və arenaya yaxınlaşdıqda konki rezervasiyasını aktivləşdirə bilərsiniz."
        );
        sendHtml(toEmail, subject, html);
    }

    @Async
    public void sendTicketReviewDecision(String toEmail,
                                         String fullName,
                                         String ticketCode,
                                         boolean approved,
                                         String reason) {
        if (toEmail == null || toEmail.isBlank()) {
            return;
        }
        String subject = approved
                ? "HƏİKK Buz Arenası — Biletiniz təsdiqləndi (" + ticketCode + ")"
                : "HƏİKK Buz Arenası — Bilet təsdiqi rədd edildi (" + ticketCode + ")";
        String badge = approved
                ? "<div style='color:#34d399;font-weight:700;font-size:16px;margin:10px 0;'>✅ Biletiniz kassir tərəfindən təsdiqləndi! QR kodunuz artıq aktivdir.</div>"
                : "<div style='color:#f87171;font-weight:700;font-size:15px;margin:10px 0;'>❌ Bilet təsdiqi rədd edildi: "
                + escape(reason == null ? "Sənəd qaydalara uyğun deyil." : reason)
                + "<br/><span style='color:#cbd5e1;font-weight:400;font-size:13px;'>Ödənişiniz avtomatik geri qaytarıldı (Refund).</span></div>";
        String html = buildCardHtml(
                approved ? "Bilet təsdiqləndi" : "Bilet təsdiqi rədd edildi",
                "Hörmətli <b>" + escape(fullName) + "</b>,",
                "<b>" + escape(ticketCode) + "</b> nömrəli biletiniz üzrə yoxlama nəticəsi:",
                badge,
                "Heydər Əliyev adına İdman və Konsert Kompleksi — Buz Arenası"
        );
        sendHtml(toEmail, subject, html);
    }

    @Async
    public void sendRefundConfirmation(String toEmail,
                                       String fullName,
                                       String ticketCode,
                                       String amountText) {
        if (toEmail == null || toEmail.isBlank()) {
            return;
        }
        String subject = "HƏİKK Buz Arenası — Ödənişiniz geri qaytarıldı (" + ticketCode + ")";
        String details = "<div style='background:#0f172a;padding:16px;border-radius:12px;margin:12px 0;color:#e2e8f0;font-size:14px;line-height:1.7;'>"
                + "<div><b>Bilet / QR Kodu:</b> <span style='color:#38bdf8;font-family:monospace;font-size:16px;'>" + escape(ticketCode) + "</span></div>"
                + "<div><b>Geri qaytarılan məbləğ:</b> " + escape(amountText) + "</div>"
                + "</div>";
        String html = buildCardHtml(
                "Bilet geri qaytarıldı",
                "Hörmətli <b>" + escape(fullName) + "</b>,",
                "Sorğunuza əsasən biletiniz ləğv edildi və ödənişiniz geri qaytarıldı.",
                details,
                "Bu bilet artıq istifadə oluna bilməz. Yeni bilet almaq üçün saytımıza yenidən daxil ola bilərsiniz."
        );
        sendHtml(toEmail, subject, html);
    }

    private void sendHtml(String to, String subject, String html) {
        if (!isSmtpConfigured()) {
            log.info("[MAIL-SIMULATION] SMTP konfiqurasiya olunmayıb. Alıcı={}, Mövzu={}", to, subject);
            return;
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(html, true);
            mailSender.send(message);
            log.info("E-poçt uğurla göndərildi: to={}, subject={}", to, subject);
        } catch (Exception ex) {
            log.warn("E-poçt göndərilə bilmədi (to={}): {}", to, ex.getMessage());
        }
    }

    private String buildCardHtml(String title, String greeting, String intro, String highlightBlock, String footer) {
        return "<div style='background:#020617;padding:28px;font-family:Segoe UI,Arial,sans-serif;color:#f8fafc;'>"
                + "<div style='max-width:560px;margin:0 auto;background:#0b1220;border:1px solid #1e293b;border-radius:16px;padding:28px;'>"
                + "<div style='font-size:12px;text-transform:uppercase;letter-spacing:2px;color:#38bdf8;font-weight:700;'>Heydər Əliyev İdman və Konsert Kompleksi · Buz Arenası</div>"
                + "<h2 style='margin:8px 0 16px;color:#ffffff;font-size:22px;'>" + title + "</h2>"
                + "<p style='color:#cbd5e1;font-size:14px;'>" + greeting + "</p>"
                + "<p style='color:#cbd5e1;font-size:14px;line-height:1.6;'>" + intro + "</p>"
                + highlightBlock
                + "<p style='color:#94a3b8;font-size:12px;margin-top:20px;border-top:1px solid #1e293b;padding-top:14px;'>" + footer + "</p>"
                + "</div></div>";
    }

    private String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
