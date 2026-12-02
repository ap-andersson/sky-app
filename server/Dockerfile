# The UI is built once (it's the same for every platform); Go cross-compiles on the build
# machine for the target platform (arm64 for hotbox).
FROM --platform=$BUILDPLATFORM node:22-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM --platform=$BUILDPLATFORM golang:1.26-alpine AS build
ARG TARGETOS TARGETARCH
ARG VERSION=dev
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
COPY --from=web /web/dist ./web/dist
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags="-s -w -X main.version=${VERSION}" -o /out/sky-alert ./cmd/sky-alert

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/sky-alert /sky-alert
EXPOSE 8000
ENTRYPOINT ["/sky-alert"]
