// Command archcheck enforces Cognora Go architectural and style rules via Go AST.
package main

import (
	"flag"
	"fmt"
	"io"
	"os"
)

func main() {
	os.Exit(run(os.Args[1:], os.Stdout, os.Stderr))
}

func run(args []string, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("archcheck", flag.ContinueOnError)
	fs.SetOutput(stderr)
	root := fs.String("root", ".", "module root directory to inspect")
	if err := fs.Parse(args); err != nil {
		return 2
	}

	report, err := CheckDir(*root)
	if err != nil {
		_, _ = fmt.Fprintf(stderr, "archcheck: %v\n", err)
		return 2
	}

	for _, item := range report.Issues {
		_, _ = fmt.Fprintf(
			stdout,
			"%s:%d: [%s] %s: %s\n",
			item.File,
			item.Line,
			item.Severity,
			item.Rule,
			item.Message,
		)
	}

	if report.ErrCount() > 0 {
		_, _ = fmt.Fprintf(
			stderr,
			"archcheck failed: %d error(s), %d warning(s)\n",
			report.ErrCount(),
			report.WarnCount(),
		)
		return 1
	}
	return 0
}
