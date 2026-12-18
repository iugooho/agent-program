FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package

FROM flink:1.19-scala_2.12-java17

COPY --from=build /workspace/target/tripstar-streaming.jar /opt/flink/usrlib/tripstar-streaming.jar
