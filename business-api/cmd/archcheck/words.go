package main

import (
	"fmt"
	"go/ast"
	"go/token"
	"strings"
	"unicode"
)

const (
	wordWarnLimit = 5
	wordErrLimit  = 6
)

// protoMethods lists gRPC contract RPC method names exempted from word limits.
var protoMethods = map[string]bool{
	"PingAssistantHarness":    true,
	"ExecuteTurn":             true,
	"InterpretReport":         true,
	"GenerateRecommendations": true,
	"QuickReaderChat":         true,
	"CorrectText":             true,
	"PingInference":           true,
	"RecognizeOcr":            true,
	"TranscribeAsr":           true,
	"TranscribeAsrStream":     true,
	"PhotoSolve":              true,
	"PhotoJudge":              true,
	"ReciteReview":            true,
	"PingBusinessTool":        true,
	"ExecuteBusinessTool":     true,
	"Check":                   true,
	"Watch":                   true,
}

func checkWords(ctx *fileCtx) {
	grpcTypes := findGRPCServers(ctx.file)
	for _, decl := range ctx.file.Decls {
		switch d := decl.(type) {
		case *ast.GenDecl:
			if d.Tok == token.CONST || d.Tok == token.VAR {
				checkValueSpecs(ctx, d.Specs, nil)
			}
		case *ast.FuncDecl:
			checkFuncDecl(ctx, d, grpcTypes)
		}
	}
}

// findGRPCServers records structs embedding protobuf Unimplemented*Server types.
func findGRPCServers(file *ast.File) map[string]bool {
	out := make(map[string]bool)
	for _, decl := range file.Decls {
		gen, ok := decl.(*ast.GenDecl)
		if !ok || gen.Tok != token.TYPE {
			continue
		}
		for _, spec := range gen.Specs {
			ts, ok := spec.(*ast.TypeSpec)
			if !ok {
				continue
			}
			st, ok := ts.Type.(*ast.StructType)
			if !ok || st.Fields == nil {
				continue
			}
			if embedsGRPCServer(st.Fields.List) {
				out[ts.Name.Name] = true
			}
		}
	}
	return out
}

func embedsGRPCServer(fields []*ast.Field) bool {
	for _, f := range fields {
		if len(f.Names) > 0 {
			continue
		}
		name := embeddedTypeName(f.Type)
		if strings.HasPrefix(name, "Unimplemented") && strings.HasSuffix(name, "Server") {
			return true
		}
	}
	return false
}

func embeddedTypeName(expr ast.Expr) string {
	switch t := expr.(type) {
	case *ast.StarExpr:
		return embeddedTypeName(t.X)
	case *ast.SelectorExpr:
		return t.Sel.Name
	case *ast.Ident:
		return t.Name
	default:
		return ""
	}
}

func checkFuncDecl(ctx *fileCtx, d *ast.FuncDecl, grpcTypes map[string]bool) {
	if !isExemptMethod(d, grpcTypes) {
		checkIdent(ctx, d.Name, "function")
	}
	seen := make(map[string]bool)
	checkFields(ctx, d.Recv, seen)
	if d.Type != nil {
		checkFields(ctx, d.Type.Params, seen)
		checkFields(ctx, d.Type.Results, seen)
	}
	if d.Body != nil {
		checkBody(ctx, d.Body, seen)
	}
}

func isExemptMethod(d *ast.FuncDecl, grpcTypes map[string]bool) bool {
	name := d.Name.Name
	if name == "_" || name == "init" || name == "main" {
		return true
	}
	if strings.HasPrefix(name, "mustEmbedUnimplemented") {
		return true
	}
	if protoMethods[name] {
		return true
	}
	if d.Recv == nil || len(d.Recv.List) == 0 {
		return false
	}
	recv := embeddedTypeName(d.Recv.List[0].Type)
	return grpcTypes[recv] && ast.IsExported(name)
}

func checkFields(ctx *fileCtx, list *ast.FieldList, seen map[string]bool) {
	if list == nil {
		return
	}
	for _, field := range list.List {
		for _, id := range field.Names {
			checkLocalIdent(ctx, id, "parameter", seen)
		}
	}
}

func checkValueSpecs(ctx *fileCtx, specs []ast.Spec, seen map[string]bool) {
	for _, spec := range specs {
		vs, ok := spec.(*ast.ValueSpec)
		if !ok {
			continue
		}
		for _, id := range vs.Names {
			if seen != nil {
				checkLocalIdent(ctx, id, "local", seen)
			} else {
				checkIdent(ctx, id, "global")
			}
		}
	}
}

func checkBody(ctx *fileCtx, body *ast.BlockStmt, seen map[string]bool) {
	ast.Inspect(body, func(n ast.Node) bool {
		switch node := n.(type) {
		case *ast.FuncLit:
			litSeen := make(map[string]bool)
			if node.Type != nil {
				checkFields(ctx, node.Type.Params, litSeen)
				checkFields(ctx, node.Type.Results, litSeen)
			}
			if node.Body != nil {
				checkBody(ctx, node.Body, litSeen)
			}
			return false
		case *ast.GenDecl:
			if node.Tok == token.CONST || node.Tok == token.VAR {
				checkValueSpecs(ctx, node.Specs, seen)
			}
		case *ast.AssignStmt:
			if node.Tok == token.DEFINE {
				for _, lhs := range node.Lhs {
					if id, ok := lhs.(*ast.Ident); ok {
						checkLocalIdent(ctx, id, "local", seen)
					}
				}
			}
		case *ast.RangeStmt:
			if node.Tok == token.DEFINE {
				checkRangeIdent(ctx, node.Key, seen)
				checkRangeIdent(ctx, node.Value, seen)
			}
		}
		return true
	})
}

func checkRangeIdent(ctx *fileCtx, expr ast.Expr, seen map[string]bool) {
	if id, ok := expr.(*ast.Ident); ok {
		checkLocalIdent(ctx, id, "local", seen)
	}
}

func checkLocalIdent(ctx *fileCtx, id *ast.Ident, kind string, seen map[string]bool) {
	if id == nil || id.Name == "_" || seen[id.Name] {
		return
	}
	seen[id.Name] = true
	checkIdent(ctx, id, kind)
}

func checkIdent(ctx *fileCtx, id *ast.Ident, kind string) {
	if id == nil || id.Name == "_" {
		return
	}
	words := splitWords(id.Name)
	count := len(words)
	if count >= wordErrLimit {
		ctx.add(
			id.Pos(),
			SeverityError,
			"word-cap",
			fmt.Sprintf("%s %q has %d words (max 4, fail at %d)", kind, id.Name, count, wordErrLimit),
		)
		return
	}
	if count >= wordWarnLimit {
		ctx.add(
			id.Pos(),
			SeverityWarn,
			"word-cap",
			fmt.Sprintf("%s %q has %d words (warn at %d)", kind, id.Name, count, wordWarnLimit),
		)
	}
}

// splitWords splits camelCase and snake_case identifiers while treating
// continuous uppercase sequences as a single word (e.g. NewMTLSDialOption -> 4).
func splitWords(name string) []string {
	var words []string
	for _, part := range strings.Split(name, "_") {
		if part == "" {
			continue
		}
		words = append(words, splitCamel(part)...)
	}
	return words
}

func splitCamel(part string) []string {
	runes := []rune(part)
	if len(runes) == 0 {
		return nil
	}
	var out []string
	start := 0
	for i := 1; i < len(runes); i++ {
		if isWordBoundary(runes, i) {
			out = append(out, string(runes[start:i]))
			start = i
		}
	}
	out = append(out, string(runes[start:]))
	return out
}

func isWordBoundary(runes []rune, i int) bool {
	prev := runes[i-1]
	curr := runes[i]
	if !unicode.IsUpper(curr) {
		return false
	}
	if unicode.IsLower(prev) || unicode.IsDigit(prev) {
		return true
	}
	return unicode.IsUpper(prev) && i+1 < len(runes) && unicode.IsLower(runes[i+1])
}
