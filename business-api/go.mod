module github.com/Kuaghara/cognora/business-api

go 1.27

replace github.com/Kuaghara/cognora/api/proto/gen/go => ../api/proto/gen/go

require (
	github.com/DATA-DOG/go-sqlmock v1.5.2
	github.com/Kuaghara/cognora/api/proto/gen/go v0.0.0
	github.com/alicebob/miniredis/v2 v2.41.0
	github.com/go-chi/chi/v5 v5.5.0
	github.com/go-sql-driver/mysql v1.11.0
	github.com/golang-jwt/jwt/v5 v5.4.0
	github.com/gorilla/websocket v1.5.3
	github.com/jmoiron/sqlx v1.4.0
	github.com/redis/go-redis/v9 v9.24.1
	golang.org/x/crypto v0.59.0
	google.golang.org/grpc v1.85.0
	gopkg.in/yaml.v3 v3.0.1
)

require (
	filippo.io/edwards25519 v1.2.0 // indirect
	github.com/cespare/xxhash/v2 v2.3.0 // indirect
	github.com/yuin/gopher-lua v1.1.1 // indirect
	go.uber.org/atomic v1.12.0 // indirect
	golang.org/x/net v0.62.0 // indirect
	golang.org/x/sys v0.50.0 // indirect
	golang.org/x/text v0.44.0 // indirect
	google.golang.org/genproto/googleapis/rpc v0.0.0-20260817212433-ac3dfec99bb1 // indirect
	google.golang.org/protobuf v1.36.12 // indirect
)
