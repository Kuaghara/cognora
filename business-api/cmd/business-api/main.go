// Command business-api 启动知间（Cognora）Go 业务 API 与内部反向工具 gRPC 服务端。
package main

import (
	"context"
	"os"
	"os/signal"
	"syscall"

	"github.com/Kuaghara/cognora/business-api/internal/composition"
)

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	if err := composition.Run(ctx, ""); err != nil {
		os.Exit(1)
	}
}
