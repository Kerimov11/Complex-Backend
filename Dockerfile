# Stage 1: Build
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x ./mvnw && ./mvnw dependency:go-offline -B || true
COPY src ./src
RUN ./mvnw clean package -DskipTests

# Stage 2: Run
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN mkdir -p /app/data
COPY --from=builder /app/target/*.jar app.jar
# Seans saatları Bakı vaxtı ilədir (proqram də default qurşağı özü təyin edir).
ENV TZ=Asia/Baku
ENV PORT=8080
EXPOSE 8080
# Zəif CPU-lu (Render pulsuz) konteynerdə daha tez başlamaq üçün: yalnız C1 JIT (C2 kompilyasiyası başlanğıcda
# CPU-nu tutmasın), sadə GC və yaddaş limitinə uyğun heap. Trafik az olduğu üçün pik performans itkisi əhəmiyyətsizdir.
ENTRYPOINT ["java", "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", "-XX:MaxRAMPercentage=75", "-Xss512k", "-Duser.timezone=Asia/Baku", "-jar", "app.jar"]
