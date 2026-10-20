FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY . ./
RUN mvn -q -pl app -am -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends wget \
        tesseract-ocr tesseract-ocr-spa tesseract-ocr-eng \
    && rm -rf /var/lib/apt/lists/*
# tessdata de Tesseract: sin esto el OCR busca en el CWD, no carga idiomas y
# Tesseract hace SIGSEGV y mata la JVM al reconocer una imagen.
ENV TESSDATA_PREFIX=/usr/share/tesseract-ocr/5/tessdata
WORKDIR /app
COPY --from=build /build/app/target/llm-service-0.0.1-SNAPSHOT.jar app.jar
EXPOSE 8086 8087
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
