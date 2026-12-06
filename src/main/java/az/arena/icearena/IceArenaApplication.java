// File: src/main/java/az/arena/icearena/IceArenaApplication.java
package az.arena.icearena;

import jakarta.annotation.PostConstruct;
import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class IceArenaApplication {

    /**
     * Seans saatları, "bu gün" və bütün vaxt müqayisələri Bakı vaxtı ilə aparılır. Server (məs. Docker/Render)
     * UTC-də işləyirsə {@code LocalDateTime.now()} 4 saat geri qalardı; ona görə JVM-in default qurşağı
     * həmişə Bakıya təyin olunur.
     */
    public static final String APP_TIME_ZONE = "Asia/Baku";

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone(APP_TIME_ZONE));
        SpringApplication.run(IceArenaApplication.class, args);
    }

    /** Testlər və digər başlatma yolları üçün (main() çağırılmadıqda). */
    @PostConstruct
    void ensureDefaultTimeZone() {
        TimeZone.setDefault(TimeZone.getTimeZone(APP_TIME_ZONE));
    }
}
