FROM golang:1.25-alpine AS build
RUN CGO_ENABLED=0 go install -ldflags="-s -w" github.com/minio/minio@v0.0.0-20260212201848-7aac2a2c5b7c

FROM alpine:3.23
COPY --from=build /go/bin/minio /usr/local/bin/minio
RUN mkdir /data && chown 10001:10001 /data
USER 10001:10001
ENTRYPOINT ["minio"]
CMD ["server", "/data"]
