# JetBridge LSP Plugin

Claude Code plugin that bridges to JetBrains IDE PSI for enhanced code intelligence.

## Features

- textDocument/hover - Rich hover information from IDE
- textDocument/definition - Go to definition
- textDocument/references - Find all references
- textDocument/implementation - Find implementations
- textDocument/documentSymbol - Document outline
- workspace/symbol - Global symbol search

## Requirements

1. JetBrains IDE with JetBridge plugin installed and project open
2. Bun runtime installed

## Usage

Test the plugin:
```bash
claude --plugin-dir /path/to/jetbridge-plugin
```

## Supported Languages

- Ruby (.rb, .erb, .rake, .gemspec)
- Kotlin (.kt, .kts)
- Java (.java)
- Python (.py, .pyi)
- JavaScript (.js, .jsx, .mjs)
- TypeScript (.ts, .tsx, .mts)
