# OfflinePay educational simulator — container image for hosted demos.
# Build:  docker build -t offlinepay .
# Run:    docker run --rm -p 8080:8080 -e PORT=8080 offlinepay
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Tolerate a Windows (CRLF) checkout of the wrapper script; harmless when it is already LF.
RUN sed -i 's/\r$//' mvnw && sh mvnw -B -ntp -q dependency:go-offline
COPY src src
RUN sh mvnw -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --no-create-home offlinepay
COPY --from=build /src/target/upi-offline-mesh-0.0.1-SNAPSHOT.jar app.jar
# The advisory risk model is read from ./ml/model.json relative to the working directory.
COPY ml/model.json ml/model.json
# Hosted defaults. The application itself defaults to 127.0.0.1 when run outside this image.
# OPERATOR_PASSWORD (min 16 chars) is NOT set here: supply it at runtime. Because SERVER_ADDRESS is
# 0.0.0.0, the application refuses to start without it. HOSTED_RESET_MINUTES=0 keeps demo state until restart.
ENV SERVER_ADDRESS=0.0.0.0 \
    RATE_LIMIT_PER_MINUTE=60 \
    HOSTED_RESET_MINUTES=0 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70"
USER offlinepay
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
