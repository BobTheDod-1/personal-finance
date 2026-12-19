FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml checkstyle.xml ./
COPY src ./src
RUN mvn --batch-mode verify

FROM eclipse-temurin:17-jre
WORKDIR /app
RUN mkdir /data && chown 10001:10001 /data
COPY --from=build /build/target/personal-finance-1.0.0.jar /app/personal-finance.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/personal-finance.jar"]
CMD ["/data"]
