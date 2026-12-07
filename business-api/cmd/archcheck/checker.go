package main

import (
	"bufio"
	"bytes"
	"fmt"
	"go/ast"
	"go/parser"
	"go/token"
	"io/fs"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

const (
	lineWarnLimit = 400
	lineErrLimit  = 500
)

// Severity classifies an archcheck diagnostic.
type Severity string

const (
	// SeverityWarn marks a non-fatal style or size warning.
	SeverityWarn Severity = "warn"
	// SeverityError marks a blocking rule violation.
	SeverityError Severity = "error"
)

// Issue describes one diagnostic finding in a source file.
type Issue struct {
	File     string
	Line     int
	Severity Severity
	Rule     string
	Message  string
}

// Report collects all findings produced by CheckDir.
type Report struct {
	Issues []Issue
}

// WarnCount returns the number of warning findings.
func (r Report) WarnCount() int {
	n := 0
	for _, item := range r.Issues {
		if item.Severity == SeverityWarn {
			n++
		}
	}
	return n
}

// ErrCount returns the number of error findings.
func (r Report) ErrCount() int {
	n := 0
	for _, item := range r.Issues {
		if item.Severity == SeverityError {
			n++
		}
	}
	return n
}

type fileCtx struct {
	relPath string
	pkgDir  string
	fset    *token.FileSet
	file    *ast.File
	issues  []Issue
}

func (c *fileCtx) add(pos token.Pos, sev Severity, rule, msg string) {
	line := 1
	if pos.IsValid() {
		line = c.fset.Position(pos).Line
	}
	c.issues = append(c.issues, Issue{
		File:     c.relPath,
		Line:     line,
		Severity: sev,
		Rule:     rule,
		Message:  msg,
	})
}

// CheckDir scans all production Go files under root and returns sorted diagnostics.
func CheckDir(root string) (Report, error) {
	absRoot, err := filepath.Abs(root)
	if err != nil {
		return Report{}, fmt.Errorf("resolve root: %w", err)
	}

	var all []Issue
	walkErr := filepath.WalkDir(absRoot, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if d.IsDir() {
			if shouldSkipDir(absRoot, p, d.Name()) {
				return filepath.SkipDir
			}
			return nil
		}
		if !isProdGoFile(d.Name()) {
			return nil
		}

		rel, relErr := filepath.Rel(absRoot, p)
		if relErr != nil {
			return fmt.Errorf("rel path %s: %w", p, relErr)
		}
		found, checkErr := checkFile(p, filepath.ToSlash(rel))
		if checkErr != nil {
			return checkErr
		}
		all = append(all, found...)
		return nil
	})
	if walkErr != nil {
		return Report{}, walkErr
	}

	sort.Slice(all, func(i, j int) bool {
		if all[i].File != all[j].File {
			return all[i].File < all[j].File
		}
		if all[i].Line != all[j].Line {
			return all[i].Line < all[j].Line
		}
		if all[i].Rule != all[j].Rule {
			return all[i].Rule < all[j].Rule
		}
		return all[i].Message < all[j].Message
	})
	return Report{Issues: all}, nil
}

func shouldSkipDir(root, cur, name string) bool {
	if cur == root {
		return false
	}
	if strings.HasPrefix(name, ".") {
		return true
	}
	return name == "vendor" || name == "testdata"
}

func isProdGoFile(name string) bool {
	if !strings.HasSuffix(name, ".go") {
		return false
	}
	if strings.HasSuffix(name, "_test.go") {
		return false
	}
	if strings.HasSuffix(name, ".pb.go") {
		return false
	}
	return true
}

func checkFile(fullPath, relPath string) ([]Issue, error) {
	src, err := os.ReadFile(fullPath)
	if err != nil {
		return nil, fmt.Errorf("read %s: %w", relPath, err)
	}
	if isGenFile(src) {
		return nil, nil
	}

	fset := token.NewFileSet()
	parsed, err := parser.ParseFile(fset, relPath, src, parser.ParseComments)
	if err != nil {
		return nil, fmt.Errorf("parse %s: %w", relPath, err)
	}

	pkgDir := filepath.ToSlash(filepath.Dir(relPath))
	ctx := &fileCtx{
		relPath: relPath,
		pkgDir:  pkgDir,
		fset:    fset,
		file:    parsed,
	}

	checkLines(ctx, src)
	checkImports(ctx)
	checkWords(ctx)
	checkCode(ctx)
	return ctx.issues, nil
}

func isGenFile(src []byte) bool {
	sc := bufio.NewScanner(bytes.NewReader(src))
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if strings.HasPrefix(line, "package ") {
			return false
		}
		if strings.HasPrefix(line, "// Code generated ") &&
			strings.HasSuffix(line, " DO NOT EDIT.") {
			return true
		}
	}
	return false
}

func checkLines(ctx *fileCtx, src []byte) {
	lines := countLines(src)
	if lines > lineErrLimit {
		ctx.issues = append(ctx.issues, Issue{
			File:     ctx.relPath,
			Line:     lines,
			Severity: SeverityError,
			Rule:     "file-lines",
			Message:  fmt.Sprintf("file has %d lines (max %d)", lines, lineErrLimit),
		})
		return
	}
	if lines >= lineWarnLimit {
		ctx.issues = append(ctx.issues, Issue{
			File:     ctx.relPath,
			Line:     lines,
			Severity: SeverityWarn,
			Rule:     "file-lines",
			Message:  fmt.Sprintf("file has %d lines (warn at %d)", lines, lineWarnLimit),
		})
	}
}

func countLines(src []byte) int {
	if len(src) == 0 {
		return 0
	}
	n := bytes.Count(src, []byte{'\n'})
	if src[len(src)-1] != '\n' {
		n++
	}
	return n
}
