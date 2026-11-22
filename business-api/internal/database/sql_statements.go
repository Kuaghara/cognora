package database

import (
	"errors"
	"strings"
)

// splitSQLStatements separates a trusted migration file into executable
// statements without treating semicolons inside strings or comments as
// delimiters. Migration SQL is embedded and trusted, so a deliberately small
// scanner is sufficient here.
func splitSQLStatements(sql string) ([]string, error) {
	statements := make([]string, 0, 4)
	var buffer strings.Builder
	var quote byte
	for index := 0; index < len(sql); index++ {
		character := sql[index]
		next := byte(0)
		if index+1 < len(sql) {
			next = sql[index+1]
		}

		if quote != 0 {
			buffer.WriteByte(character)
			if character == '\\' && index+1 < len(sql) {
				index++
				buffer.WriteByte(sql[index])
				continue
			}
			if character == quote {
				if next == quote {
					index++
					buffer.WriteByte(next)
					continue
				}
				quote = 0
			}
			continue
		}

		switch character {
		case '\'', '"', '`':
			quote = character
			buffer.WriteByte(character)
		case '-':
			if next == '-' && (index+2 >= len(sql) || isSQLSpace(sql[index+2])) {
				index += 2
				for index < len(sql) && sql[index] != '\n' {
					index++
				}
				buffer.WriteByte(' ')
			} else {
				buffer.WriteByte(character)
			}
		case '#':
			index++
			for index < len(sql) && sql[index] != '\n' {
				index++
			}
			buffer.WriteByte(' ')
		case '/':
			if next == '*' {
				end := strings.Index(sql[index+2:], "*/")
				if end < 0 {
					return nil, errors.New("unterminated block comment in migration")
				}
				index += end + 3
				buffer.WriteByte(' ')
			} else {
				buffer.WriteByte(character)
			}
		case ';':
			appendSQLStatement(&statements, buffer.String())
			buffer.Reset()
		default:
			buffer.WriteByte(character)
		}
	}
	if quote != 0 {
		return nil, errors.New("unterminated quoted string in migration")
	}
	appendSQLStatement(&statements, buffer.String())
	return statements, nil
}

func appendSQLStatement(statements *[]string, statement string) {
	if trimmed := strings.TrimSpace(statement); trimmed != "" {
		*statements = append(*statements, trimmed)
	}
}

func isSQLSpace(value byte) bool {
	switch value {
	case ' ', '\t', '\r', '\n', '\f':
		return true
	default:
		return false
	}
}
