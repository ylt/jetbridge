/**
 * JetBridge LSP Server
 * Routes LSP requests to JetBrains IDEs via TCP
 */

import {
  createConnection,
  ProposedFeatures,
  TextDocumentSyncKind,
  type InitializeParams,
  type InitializeResult,
} from "vscode-languageserver/node";
import { Readable, Writable } from "stream";

import { IDEDiscovery } from "./discovery/IDEDiscovery";
import { ConnectionManager } from "./connections/ConnectionManager";
import { Router } from "./routing/Router";
import { log } from "./util/paths";

// Initialize components
const discovery = new IDEDiscovery();
const connectionManager = new ConnectionManager();
const router = new Router(connectionManager);

// Create LSP connection over stdio
// Wrap Bun's stdin/stdout as Node streams for vscode-languageserver
const connection = createConnection(
  ProposedFeatures.all,
  process.stdin as unknown as Readable,
  process.stdout as unknown as Writable
);

// Wire up discovery events
discovery.on("ideConnected", (info) => {
  connectionManager.register(info);
});

discovery.on("ideDisconnected", (info) => {
  connectionManager.unregister(info.projectPath);
});

// Start discovery immediately (before initialize)
discovery.start().catch((err) => {
  log(`Discovery failed to start: ${err.message}`);
});

// Handle initialize - respond immediately with capabilities
connection.onInitialize((_params: InitializeParams): InitializeResult => {
  log("Received initialize request");

  return {
    capabilities: {
      textDocumentSync: TextDocumentSyncKind.None,
      hoverProvider: true,
      definitionProvider: true,
      referencesProvider: true,
      implementationProvider: true,
      documentSymbolProvider: true,
      workspaceSymbolProvider: true,
      callHierarchyProvider: true,
    },
    serverInfo: {
      name: "JetBridge",
      version: "2.0.0",
    },
  };
});

connection.onInitialized(() => {
  log(`Initialized with ${connectionManager.size} IDE(s) discovered`);
});

// Route text document requests
connection.onHover((params) => router.hover(params));
connection.onDefinition((params) => router.definition(params));
connection.onReferences((params) => router.references(params));
connection.onImplementation((params) => router.implementation(params));
connection.onDocumentSymbol((params) => router.documentSymbol(params));

// Route workspace requests
connection.onWorkspaceSymbol((params) => router.workspaceSymbol(params));

// Route call hierarchy requests
connection.languages.callHierarchy.onPrepare((params) => router.prepareCallHierarchy(params));
connection.languages.callHierarchy.onIncomingCalls((params) => router.incomingCalls(params));
connection.languages.callHierarchy.onOutgoingCalls((params) => router.outgoingCalls(params));

// Handle shutdown
connection.onShutdown(() => {
  log("Shutting down...");
  discovery.stop();
  connectionManager.disconnectAll();
});

// Handle signals gracefully (exit 0, not 1)
process.on("SIGTERM", () => {
  log("Received SIGTERM, shutting down...");
  discovery.stop();
  connectionManager.disconnectAll();
  process.exit(0);
});

process.on("SIGINT", () => {
  log("Received SIGINT, shutting down...");
  discovery.stop();
  connectionManager.disconnectAll();
  process.exit(0);
});

// Log unhandled errors
process.on("uncaughtException", (err) => {
  log(`Uncaught exception: ${err.message}\n${err.stack}`);
  process.exit(1);
});

process.on("unhandledRejection", (reason) => {
  log(`Unhandled rejection: ${reason}`);
});

// Start listening
log("JetBridge LSP Server starting...");
connection.listen();
