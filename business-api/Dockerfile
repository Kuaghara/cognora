# Build from the repository root so config/app.yaml is available to the image:
# docker build -f business-api/Dockerfile -t zhijian-business-api .
FROM golang:1.23-alpine AS build

ARG GOPROXY=https://proxy.golang.org,direct
ENV GOPROXY=${GOPROXY}

WORKDIR /src
COPY api/proto/gen/go ./api/proto/gen/go
COPY business-api/go.mod business-api/go.sum ./business-api/
WORKDIR /src/business-api
RUN go mod download

COPY business-api/ ./
RUN CGO_ENABLED=0 GOOS=linux go build \
    -trimpath \
    -ldflags="-s -w" \
    -o /out/business-api \
    ./cmd/business-api

FROM gcr.io/distroless/static-debian12:nonroot

WORKDIR /app
COPY --from=build /out/business-api /app/business-api
COPY config/app.yaml /app/config/app.yaml

ENV APP_PROFILE=docker
EXPOSE 8080 9092
USER nonroot:nonroot
ENTRYPOINT ["/app/business-api"]
