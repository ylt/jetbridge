/**
 * IDE Discovery Service
 * Watches ~/.jetbridge/*.json for running IDE instances
 */

import { readdir, readFile, watch } from "fs/promises";
import { join } from "path";
import { homedir } from "os";
import { EventEmitter } from "events";
import type { PortInfo } from "../util/types";
import { log } from "../util/paths";

export interface IDEDiscoveryEvents {
  ideConnected: (info: PortInfo) => void;
  ideDisconnected: (info: PortInfo) => void;
}

export class IDEDiscovery extends EventEmitter {
  private knownIDEs: Map<string, PortInfo> = new Map(); // key = filename
  private pollInterval: ReturnType<typeof setInterval> | null = null;
  private abortController: AbortController | null = null;
  private registryPath: string;

  constructor(pollIntervalMs: number = 5000) {
    super();
    // Use Windows home directory for registry (bun.exe runs on Windows)
    this.registryPath = join(homedir(), ".jetbridge");
    this.pollIntervalMs = pollIntervalMs;
  }

  private pollIntervalMs: number;

  async start(): Promise<void> {
    log(`Starting IDE discovery, watching: ${this.registryPath}`);

    // Initial scan
    await this.scanRegistry();

    // Start file watcher (best-effort, may not work reliably in WSL)
    this.startWatcher();

    // Poll as safety net
    this.pollInterval = setInterval(() => this.scanRegistry(), this.pollIntervalMs);
  }

  stop(): void {
    if (this.pollInterval) {
      clearInterval(this.pollInterval);
      this.pollInterval = null;
    }
    if (this.abortController) {
      this.abortController.abort();
      this.abortController = null;
    }
  }

  private async startWatcher(): Promise<void> {
    try {
      this.abortController = new AbortController();
      const watcher = watch(this.registryPath, { signal: this.abortController.signal });

      (async () => {
        try {
          for await (const event of watcher) {
            if (event.filename?.endsWith(".json")) {
              log(`Registry change detected: ${event.eventType} ${event.filename}`);
              await this.scanRegistry();
            }
          }
        } catch (err: any) {
          if (err.name !== "AbortError") {
            log(`Watcher error: ${err.message}`);
          }
        }
      })();

      log("File watcher started");
    } catch (err: any) {
      log(`File watching not available: ${err.message}, using polling only`);
    }
  }

  private async scanRegistry(): Promise<void> {
    let files: string[];
    try {
      files = await readdir(this.registryPath);
    } catch {
      // Directory doesn't exist yet
      return;
    }

    const currentIDEs = new Map<string, PortInfo>();

    for (const file of files) {
      if (!file.endsWith(".json")) continue;

      try {
        const content = await readFile(join(this.registryPath, file), "utf-8");
        const info: PortInfo = JSON.parse(content);

        // Basic validation
        if (typeof info.port === "number" && typeof info.projectPath === "string") {
          currentIDEs.set(file, info);
        }
      } catch {
        // Invalid file, skip
      }
    }

    // Detect new IDEs
    for (const [file, info] of currentIDEs) {
      if (!this.knownIDEs.has(file)) {
        log(`IDE connected: ${info.projectName} on port ${info.port}`);
        this.emit("ideConnected", info);
      }
    }

    // Detect disconnected IDEs
    for (const [file, info] of this.knownIDEs) {
      if (!currentIDEs.has(file)) {
        log(`IDE disconnected: ${info.projectName}`);
        this.emit("ideDisconnected", info);
      }
    }

    this.knownIDEs = currentIDEs;
  }

  /**
   * Get all currently known IDEs
   */
  getIDEs(): PortInfo[] {
    return Array.from(this.knownIDEs.values());
  }
}
