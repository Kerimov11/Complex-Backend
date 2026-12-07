# Ice Arena — Backend

Spring Boot 4 (Java 17), Spring Security + JWT, JPA (H2 lokal / PostgreSQL production).

## Lokal işə salma

```bash
# Windows PowerShell:  $env:SPRING_PROFILES_ACTIVE="dev"
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

`dev` profili (`application-dev.properties`) YALNIZ lokal üçündür: sınaq JWT/şifrələmə açarları,
məlum parollu demo hesablar (`admin/admin123`, `demo/demo123`, `cashier`, `volunteer`, `coordinator`),
şifrə bərpa kodunun log-a yazılması, Swagger, H2 konsolu və SQL log-ları.
Production-da bu profili heç vaxt aktivləşdirməyin.

## Production mühit dəyişənləri

| Dəyişən | Məcburi? | Təsvir |
|---|---|---|
| `JWT_SECRET` | **Bəli** | Ən azı 32 simvol, təsadüfi. Verilməyibsə tətbiq başlamır. |
| `ENCRYPTION_KEY` | Tövsiyə olunur | FİN/vəsiqə nömrəsinin şifrələnməsi üçün ayrıca açar. Verilməsə `JWT_SECRET` istifadə olunur. |
| `ENCRYPTION_PREVIOUS_KEYS` | Açarı dəyişəndə | Köhnə açar(lar), vergüllə. Mövcud şifrələnmiş yazıların oxunması üçün. |
| `ADMIN_PASSWORD` | İlk quraşdırmada | Bazada admin yoxdursa bu parolla ilk admin yaradılır (ən azı 10 simvol). |
| `ADMIN_USERNAME`, `ADMIN_EMAIL` | Xeyr | İlk adminin adı (default `admin`) və e-poçtu. |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Production-da | PostgreSQL. Verilməsə lokal H2 faylı istifadə olunur (konteynerdə itə bilər). |
| `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` | Şifrə bərpası, bilet alışı və geri qaytarma məktubları üçün | SMTP. Konfiqurasiya yoxdursa heç bir məktub göndərilmir. |
| `SEED_DEMO_USERS` | Xeyr | `true` olarsa məlum parollu demo hesablar yaranır. **Production-da `false` qalmalıdır.** |
| `CORS_ALLOWED_ORIGINS` | Tövsiyə olunur | Frontend ünvanı, vergüllə (məs. `https://complex-frontend.onrender.com`). Verilməsə bütün `https://*` mənşələrinə açıqdır və başlanğıcda xəbərdarlıq yazılır. |
| `RATE_LIMIT_TRUSTED_PROXY_HOPS` | Tövsiyə olunur | Proksinin arxasında neçə etibarlı proksi var (Render üçün `1`). `0` olduqda `X-Forwarded-For`-un ilk qeydi istifadə olunur (saxtalaşdırıla bilər). |
| `DEMO_PAYMENT_GATEWAY_ENABLED` | Xeyr | Default `true`: istifadəçi öz ödənişini ödəmədən "uğurlu" edə bilir (real ödəniş yoxdur). Real provayder qoşulduqda `false` edin — `/pay` bağlanır, təsdiq yalnız admin/provayder tərəfindən olur. |
| `SWAGGER_ENABLED`, `H2_CONSOLE_ENABLED`, `SHOW_SQL` | Xeyr | Default `false` (production). `dev` profilində açıqdır. |

### Köhnə açarın dəyişdirilməsi (repoda olan açar sızmış sayılır)

1. Yeni təsadüfi `JWT_SECRET` və `ENCRYPTION_KEY` yaradın.
2. Köhnə repo açarını `ENCRYPTION_PREVIOUS_KEYS` kimi verin:
   `IceArenaSecretKeyForJWTTokenGenerationMustBeVeryLongAndSecure12345678901234567890`
3. Deploy edin. Mövcud FİN/vəsiqə yazıları oxunur və növbəti saxlanışda yeni açarla yenidən şifrələnir.
   Bütün istifadəçilər bir dəfə yenidən daxil olmalı olacaq (köhnə tokenlər etibarsızdır).

## Davranış qaydaları (bilmək vacibdir)

- **Saat qurşağı:** tətbiq JVM-in default qurşağını həmişə `Asia/Baku` edir (seans saatları Bakı vaxtıdır).
  Əvvəllər UTC-də işləyən serverdə bütün vaxt müqayisələri 4 saat sürüşürdü. Qeyd: bazada köhnə
  `LocalDateTime` sütunları (yaradılma/ödəniş vaxtı) UTC ilə yazılmışdısa, onlar indi +4 saat sürüşmüş
  görünəcək; yeni yazılar düzgündür.
- **Seanslar:** hər gecə 00:10-da (Bakı) və hər başlanğıcda iş saatları cədvəli irəliyə 14 günə qədər uzadılır.
  Mövcud ən son tarixdən sonrakı günlər yaradılır; admin ortada sildiyi gün bərpa olunmur.
  Günü bağlamaq üçün silmək əvəzinə "blok" istifadə edin. Bilet satılmış seans silinə bilmir.
- **Sifariş vaxtı:** ödənilməmiş (PENDING) rezervasiya seans yerini 15 dəqiqə saxlayır, sonra avtomatik ləğv
  olunur və yeri qaytarılır; bağlı gözləyən ödəniş FAILED olur. Bir istifadəçi eyni anda ən çox 100 gözləyən
  rezervasiya saxlaya bilər.
- **Pulsuz sifarişlər:** server qiyməti yenidən hesablayır; nəticə 0 AZN-dirsə ödəniş dərhal SUCCESS olur və
  rezervasiyalar təsdiqlənir (əvvəl bu biletlər sonsuza qədər PENDING qalırdı).
- **Satış qaydaları serverdə də tətbiq olunur:** keçmiş seans, seansdan kənar vaxt, bağlanışa 30 dəqiqədən az
  qalma, seçilmiş müddətin sığmaması (yalnız müştəri axını; admin/işçi yaratmaları istisnadır).
- **Giriş qorunması:** bir istifadəçi adı üçün 15 dəqiqədə 8 uğursuz cəhddən sonra giriş 15 dəqiqə bloklanır (429).
  Şifrə bərpa kodu 5 yanlış cəhddən sonra ləğv olunur.
- **Tokenlər:** parol dəyişəndə (bərpa, profil, admin) həmin istifadəçinin köhnə tokenləri avtomatik etibarsız
  olur (401). Frontend bu halda avtomatik çıxış edib giriş pəncərəsini açır.
- **API dəyişiklikləri:** `GET /api/verification/lookup` → `POST /api/verification/lookup` (vəziyyəti dəyişir);
  `GET /api/reservations/create` silindi; `GET /api/tickets/code/{kod}` yalnız sahibinə və işçilərə açıqdır;
  giriş tələb edən ünvanlara token olmadan müraciət artıq 403 yox, 401 qaytarır.

## Testlər

```bash
./mvnw test
```

Testlər yaddaşdakı H2 bazasında işləyir (`src/test/resources/application.properties`) və lokal `./data` bazasına toxunmur.
