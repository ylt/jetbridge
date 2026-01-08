/**
 * Path utilities for WSL <-> Windows path conversion
 */
import { appendFileSync, mkdirSync } from "fs";
import { homedir } from "os";
import { join } from "path";

/**
 * Convert a WSL path to Windows path
 * /mnt/c/Users/joe/project -> C:/Users/joe/project
 */
export function wslToWindows(path: string): string {
  const match = path.match(/^\/mnt\/([a-z])\/(.*)/i);
  if (match) {
    return `${match[1].toUpperCase()}:/${match[2]}`;
  }
  return path;
}

/**
 * Convert a Windows path to WSL path
 * C:/Users/joe/project -> /mnt/c/Users/joe/project
 * C:\Users\joe\project -> /mnt/c/Users/joe/project
 */
export function windowsToWsl(path: string): string {
  const match = path.match(/^([A-Za-z]):[\\/](.*)/);
  if (match) {
    return `/mnt/${match[1].toLowerCase()}/${match[2].replace(/\\/g, "/")}`;
  }
  return path;
}

/**
 * Normalize a path for comparison (lowercase, forward slashes, Windows format)
 */
export function normalizePath(path: string): string {
  return wslToWindows(path).replace(/\\/g, "/").toLowerCase();
}

/**
 * Convert file:// URI to filesystem path
 */
export function uriToPath(uri: string): string {
  if (!uri.startsWith("file://")) {
    return uri;
  }

  let path = decodeURIComponent(uri.slice(7));

  // Handle Windows: file:///C:/... -> C:/...
  if (path.match(/^\/[A-Za-z]:\//)) {
    path = path.slice(1);
  }

  return path;
}

/**
 * Convert filesystem path to file:// URI
 */
export function pathToUri(path: string): string {
  // Normalize to forward slashes
  const normalizedPath = path.replace(/\\/g, "/");

  // Windows path needs extra leading slash
  if (normalizedPath.match(/^[A-Za-z]:\//)) {
    return `file:///${encodeURIComponent(normalizedPath).replace(/%2F/g, "/")}`;
  }

  return `file://${encodeURIComponent(normalizedPath).replace(/%2F/g, "/")}`;
}

/**
 * Logging utility - writes to file to avoid stderr issues with LSP clients
 */
const logDir = join(homedir(), ".jetbridge");
const logPath = join(logDir, "lsp.log");
let logDirCreated = false;

export function log(msg: string): void {
  if (!logDirCreated) {
    mkdirSync(logDir, { recursive: true });
    logDirCreated = true;
  }
  const timestamp = new Date().toISOString();
  appendFileSync(logPath, `${timestamp} [jetbridge] ${msg}\n`);
}
