package main

import (
	"fmt"
	"go/ast"
	"go/token"
	"path"
	"regexp"
	"strconv"
	"strings"
)

const (
	modulePrefix = "github.com/Kuaghara/cognora/business-api/"
	protoPrefix  = "github.com/Kuaghara/cognora/api/proto/gen/go"
)

var peerDomains = map[string]bool{
	"plan":           true,
	"photo":          true,
	"recite":         true,
	"wrongbook":      true,
	"recommendation": true,
	"report":         true,
	"reading":        true,
}

var (
	selectStarHead = regexp.MustCompile(`(?i)\bSELECT\s+(?:DISTINCT\s+)?(?:[A-Za-z_][A-Za-z0-9_]*\.)?\*(?:\s|,|;|$)`)
	selectStarList = regexp.MustCompile(`(?i)\bSELECT\b[^;]*,\s*(?:[A-Za-z_][A-Za-z0-9_]*\.)?\*(?:\s|,|;|$)`)
)

func checkImports(ctx *fileCtx) {
	srcDomain := domainOf(ctx.pkgDir)
	allowProto := isProtoAllowed(ctx.pkgDir)

	for _, imp := range ctx.file.Imports {
		pkgPath, err := strconv.Unquote(imp.Path.Value)
		if err != nil {
			continue
		}
		if strings.HasSuffix(path.Base(pkgPath), "fake") {
			ctx.add(
				imp.Pos(),
				SeverityError,
				"no-fake-import",
				fmt.Sprintf("production code must not import fake package %q", pkgPath),
			)
		}
		if !allowProto && isProtoImport(pkgPath) {
			ctx.add(
				imp.Pos(),
				SeverityError,
				"proto-isolated",
				fmt.Sprintf("protobuf import %q is only allowed in internal/ai and internal/transport/grpc", pkgPath),
			)
		}
		checkPeerImport(ctx, imp.Pos(), srcDomain, pkgPath)
	}
}

func checkPeerImport(ctx *fileCtx, pos token.Pos, srcDomain, pkgPath string) {
	if !peerDomains[srcDomain] {
		return
	}
	if !strings.HasPrefix(pkgPath, modulePrefix) {
		return
	}
	relImport := strings.TrimPrefix(pkgPath, modulePrefix)
	dstDomain := domainOf(relImport)
	if peerDomains[dstDomain] && dstDomain != srcDomain {
		ctx.add(
			pos,
			SeverityError,
			"no-peer-import",
			fmt.Sprintf("peer feature domain %q must not import %q", srcDomain, dstDomain),
		)
	}
}

func domainOf(relDir string) string {
	const prefix = "internal/"
	if !strings.HasPrefix(relDir, prefix) {
		return ""
	}
	rest := strings.TrimPrefix(relDir, prefix)
	if rest == "" {
		return ""
	}
	parts := strings.Split(rest, "/")
	return parts[0]
}

func isProtoAllowed(pkgDir string) bool {
	return pkgDir == "internal/ai" ||
		strings.HasPrefix(pkgDir, "internal/ai/") ||
		pkgDir == "internal/transport/grpc" ||
		strings.HasPrefix(pkgDir, "internal/transport/grpc/")
}

func isProtoImport(pkgPath string) bool {
	return pkgPath == protoPrefix || strings.HasPrefix(pkgPath, protoPrefix+"/")
}

func isConfigPkg(pkgDir string) bool {
	return pkgDir == "internal/config" || strings.HasPrefix(pkgDir, "internal/config/")
}

func isBareGoBanned(pkgDir string) bool {
	if !strings.HasPrefix(pkgDir, "internal/") {
		return false
	}
	top := domainOf(pkgDir)
	return top != "cognorautil" && top != "composition"
}

type importNames struct {
	osNames   map[string]bool
	osDot     bool
	timeNames map[string]bool
	timeDot   bool
}

func collectImports(file *ast.File) importNames {
	info := importNames{
		osNames:   make(map[string]bool),
		timeNames: make(map[string]bool),
	}
	for _, imp := range file.Imports {
		pkgPath, err := strconv.Unquote(imp.Path.Value)
		if err != nil {
			continue
		}
		alias := path.Base(pkgPath)
		if imp.Name != nil {
			alias = imp.Name.Name
		}
		if alias == "_" {
			continue
		}
		switch pkgPath {
		case "os":
			if alias == "." {
				info.osDot = true
			} else {
				info.osNames[alias] = true
			}
		case "time":
			if alias == "." {
				info.timeDot = true
			} else {
				info.timeNames[alias] = true
			}
		}
	}
	return info
}

func checkCode(ctx *fileCtx) {
	imps := collectImports(ctx.file)
	banEnv := !isConfigPkg(ctx.pkgDir)
	banGo := isBareGoBanned(ctx.pkgDir)

	walkCode(ctx, ctx.file, imps, banEnv, banGo, 0)
}

func walkCode(
	ctx *fileCtx,
	root ast.Node,
	imps importNames,
	banEnv, banGo bool,
	loopDepth int,
) {
	ast.Inspect(root, func(n ast.Node) bool {
		if n == nil {
			return false
		}
		switch node := n.(type) {
		case *ast.ForStmt:
			walkForStmt(ctx, node, imps, banEnv, banGo, loopDepth)
			return false
		case *ast.RangeStmt:
			walkRangeStmt(ctx, node, imps, banEnv, banGo, loopDepth)
			return false
		case *ast.FuncLit:
			if node.Body != nil {
				walkCode(ctx, node.Body, imps, banEnv, banGo, 0)
			}
			return false
		case *ast.GoStmt:
			if banGo {
				ctx.add(
					node.Pos(),
					SeverityError,
					"no-bare-go",
					"bare goroutine launch is forbidden; use cognorautil.TaskGroup",
				)
			}
		case *ast.CallExpr:
			checkCallExpr(ctx, node, imps, banEnv, loopDepth)
		case *ast.BasicLit:
			if node.Kind == token.STRING {
				checkSQL(ctx, node)
			}
		}
		return true
	})
}

func walkForStmt(
	ctx *fileCtx,
	node *ast.ForStmt,
	imps importNames,
	banEnv, banGo bool,
	loopDepth int,
) {
	if node.Init != nil {
		walkCode(ctx, node.Init, imps, banEnv, banGo, loopDepth)
	}
	if node.Cond != nil {
		walkCode(ctx, node.Cond, imps, banEnv, banGo, loopDepth+1)
	}
	if node.Post != nil {
		walkCode(ctx, node.Post, imps, banEnv, banGo, loopDepth+1)
	}
	if node.Body != nil {
		walkCode(ctx, node.Body, imps, banEnv, banGo, loopDepth+1)
	}
}

func walkRangeStmt(
	ctx *fileCtx,
	node *ast.RangeStmt,
	imps importNames,
	banEnv, banGo bool,
	loopDepth int,
) {
	if node.X != nil {
		walkCode(ctx, node.X, imps, banEnv, banGo, loopDepth)
	}
	if node.Body != nil {
		walkCode(ctx, node.Body, imps, banEnv, banGo, loopDepth+1)
	}
}

func checkCallExpr(
	ctx *fileCtx,
	call *ast.CallExpr,
	imps importNames,
	banEnv bool,
	loopDepth int,
) {
	if banEnv && isOSEnvCall(call.Fun, imps) {
		ctx.add(
			call.Pos(),
			SeverityError,
			"no-os-env",
			"os.Getenv/os.LookupEnv is only allowed in internal/config",
		)
	}
	if loopDepth > 0 && isTimeAfterCall(call.Fun, imps) {
		ctx.add(
			call.Pos(),
			SeverityError,
			"no-loop-time-after",
			"time.After inside loop is forbidden; use time.NewTimer or time.NewTicker",
		)
	}
}

func isOSEnvCall(fun ast.Expr, imps importNames) bool {
	switch fn := fun.(type) {
	case *ast.SelectorExpr:
		id, ok := fn.X.(*ast.Ident)
		if !ok || !imps.osNames[id.Name] {
			return false
		}
		return fn.Sel.Name == "Getenv" || fn.Sel.Name == "LookupEnv"
	case *ast.Ident:
		return imps.osDot && (fn.Name == "Getenv" || fn.Name == "LookupEnv")
	default:
		return false
	}
}

func isTimeAfterCall(fun ast.Expr, imps importNames) bool {
	switch fn := fun.(type) {
	case *ast.SelectorExpr:
		id, ok := fn.X.(*ast.Ident)
		if !ok || !imps.timeNames[id.Name] {
			return false
		}
		return fn.Sel.Name == "After"
	case *ast.Ident:
		return imps.timeDot && fn.Name == "After"
	default:
		return false
	}
}

func checkSQL(ctx *fileCtx, lit *ast.BasicLit) {
	val, err := strconv.Unquote(lit.Value)
	if err != nil {
		return
	}
	if hasSelectStar(val) {
		ctx.add(
			lit.Pos(),
			SeverityError,
			"no-select-star",
			"SQL wildcard select-star is forbidden; list explicit columns",
		)
	}
}

func hasSelectStar(sql string) bool {
	return selectStarHead.MatchString(sql) || selectStarList.MatchString(sql)
}
