/**
 * Connection Manager
 * Manages pool of IDE connections
 */

import { IDEConnection } from "./IDEConnection";
import type { PortInfo } from "../util/types";
import { normalizePath, log } from "../util/paths";

export class ConnectionManager {
  private connections: Map<string, IDEConnection> = new Map(); // key = normalized project path

  /**
   * Register a new IDE (from discovery)
   */
  register(info: PortInfo): void {
    const key = normalizePath(info.projectPath);

    // Close existing connection if any
    const existing = this.connections.get(key);
    if (existing) {
      existing.disconnect();
    }

    this.connections.set(key, new IDEConnection(info));
    log(`Registered IDE: ${info.projectName} at ${info.projectPath}`);
  }

  /**
   * Unregister an IDE (from discovery)
   */
  unregister(projectPath: string): void {
    const key = normalizePath(projectPath);
    const connection = this.connections.get(key);
    if (connection) {
      connection.disconnect();
      this.connections.delete(key);
      log(`Unregistered IDE: ${connection.projectName}`);
    }
  }

  /**
   * Find the best IDE connection for a file path
   * Uses longest-prefix matching
   */
  findForFile(filePath: string): IDEConnection | null {
    const normalizedFile = normalizePath(filePath);

    let bestMatch: IDEConnection | null = null;
    let longestMatch = 0;

    for (const [projectPath, connection] of this.connections) {
      if (normalizedFile.startsWith(projectPath) && projectPath.length > longestMatch) {
        bestMatch = connection;
        longestMatch = projectPath.length;
      }
    }

    return bestMatch;
  }

  /**
   * Get all connections (for aggregation queries like workspace/symbol)
   */
  getAllConnections(): IDEConnection[] {
    return Array.from(this.connections.values());
  }

  /**
   * Get connection count
   */
  get size(): number {
    return this.connections.size;
  }

  /**
   * Send request to a specific IDE
   */
  async sendRequest<T>(projectPath: string, method: string, params: any): Promise<T> {
    const key = normalizePath(projectPath);
    const connection = this.connections.get(key);

    if (!connection) {
      throw new Error(`No IDE connection for project: ${projectPath}`);
    }

    return connection.sendRequest<T>(method, params);
  }

  /**
   * Send request to IDE that owns the file
   */
  async sendRequestForFile<T>(filePath: string, method: string, params: any): Promise<T> {
    const connection = this.findForFile(filePath);

    if (!connection) {
      throw new Error(`No IDE found for file: ${filePath}`);
    }

    return connection.sendRequest<T>(method, params);
  }

  /**
   * Aggregate responses from all IDEs (for workspace queries)
   */
  async aggregateFromAll<T>(method: string, params: any): Promise<T[]> {
    const connections = this.getAllConnections();

    if (connections.length === 0) {
      return [];
    }

    const results = await Promise.allSettled(
      connections.map((conn) => conn.sendRequest<T>(method, params))
    );

    // Collect successful results, log failures
    const successes: T[] = [];
    for (let i = 0; i < results.length; i++) {
      const result = results[i];
      if (result.status === "fulfilled") {
        log(`Response from ${connections[i].projectName} for ${method}: ${JSON.stringify(result.value).slice(0, 500)}`);
        successes.push(result.value);
      } else {
        log(`Request to ${connections[i].projectName} failed: ${result.reason}`);
      }
    }

    return successes;
  }

  /**
   * Disconnect all IDEs
   */
  disconnectAll(): void {
    for (const connection of this.connections.values()) {
      connection.disconnect();
    }
    this.connections.clear();
  }
}
