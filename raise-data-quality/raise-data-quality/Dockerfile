# ==================================================
# Stage 1: Build the Spring Boot executable JAR
# ==================================================
FROM eclipse-temurin:21-jdk-jammy AS builder

WORKDIR /app

# Copy Maven wrapper and pom.xml first to cache downloaded dependencies
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Ensure mvnw is executable inside Linux (needed when building from Windows)
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B

# Copy the Java source code and package the application (skip tests during image build)
COPY src/ src/
RUN ./mvnw package -DskipTests -B

# ==================================================
# Stage 2: Lightweight runtime image (JRE only)
# ==================================================
FROM eclipse-temurin:21-jre-jammy

WORKDIR /app

# Copy only the compiled JAR from the builder stage
COPY --from=builder /app/target/*.jar app.jar

# Document the default Spring Boot port
EXPOSE 8080

# Start the Spring Boot server
ENTRYPOINT ["java", "-jar", "app.jar"]
