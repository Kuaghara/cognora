module github.com/Kuaghara/complection/business-api

go 1.23

require (
	github.com/DATA-DOG/go-sqlmock v1.5.2
	github.com/Kuaghara/complection/api/proto/gen/go v0.0.0
	github.com/go-sql-driver/mysql v1.9.3
	github.com/golang-jwt/jwt/v5 v5.2.2
	golang.org/x/crypto v0.26.0
	golang.org/x/text v0.17.0
	google.golang.org/grpc v1.67.1
	gopkg.in/yaml.v3 v3.0.1
)

require (
	filippo.io/edwards25519 v1.1.0 // indirect
	github.com/mozillazg/go-pinyin v0.20.0 // indirect
	golang.org/x/net v0.28.0 // indirect
	golang.org/x/sys v0.24.0 // indirect
	google.golang.org/genproto/googleapis/rpc v0.0.0-20240814211410-ddb44dafa142 // indirect
	google.golang.org/protobuf v1.36.12 // indirect
)

replace github.com/Kuaghara/complection/api/proto/gen/go => ../api/proto/gen/go
