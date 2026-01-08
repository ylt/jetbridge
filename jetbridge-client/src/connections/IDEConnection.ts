/**
 * Single IDE TCP Connection
 * Handles LSP message framing and request/response correlation
 */

import type { Socket } from "bun";
import type { PortInfo } from "../util/types";
import { log } from "../util/paths";

interface PendingRequest {
  resolve: (result: any) => void;
  reject: (error: Error) => void;
  method: string;
  timeout: ReturnType<typeof setTimeout>;
}

export type ConnectionStatus = "disconnected" | "connecting" | "connected" | "error";

export class IDEConnection {
  readonly portInfo: PortInfo;

  private socket: ReturnType<typeof Bun.connect> | null = null;
  private pendingRequests: Map<number, PendingRequest> = new Map();
  private nextRequestId = 1;
  private inputBuffer = "";
  private _status: ConnectionStatus = "disconnected";
  private reconnectAttempts = 0;
  private maxReconnectAttempts = 3;
  private reconnectDelay = 1000;
  private connectPromise: Promise<void> | null = null;

  constructor(portInfo: PortInfo) {
    this.portInfo = portInfo;
  }

  get status(): ConnectionStatus {
    return this._status;
  }

  get projectPath(): string {
    return this.portInfo.projectPath;
  }

  get projectName(): string {
    return this.portInfo.projectName;
  }

  /**
   * Connect to the IDE (lazy - call before first request)
   */
  async connect(): Promise<void> {
    if (this._status === "connected") {
      return;
    }

    // If already connecting, wait for that connection
    if (this._status === "connecting" && this.connectPromise) {
      return this.connectPromise;
    }

    this._status = "connecting";
    log(`Connecting to ${this.projectName} on port ${this.portInfo.port}...`);

    this.connectPromise = new Promise<void>((resolve, reject) => {
      Bun.connect({
        hostname: "localhost",
        port: this.portInfo.port,
        socket: {
          open: (socket) => {
            this.socket = socket as any;
            this._status = "connected";
            this.reconnectAttempts = 0;
            this.connectPromise = null;
            log(`Connected to ${this.projectName}`);
            resolve();
          },
          data: (_, data) => {
            this.handleData(data);
          },
          error: (_, error) => {
            log(`Socket error for ${this.projectName}: ${error.message}`);
            this._status = "error";
            this.connectPromise = null;
            reject(error);
          },
          close: () => {
            log(`Connection closed for ${this.projectName}`);
            this._status = "disconnected";
            this.socket = null;
            this.connectPromise = null;
            // Reject all pending requests
            for (const [id, pending] of this.pendingRequests) {
              pending.reject(new Error("Connection closed"));
              clearTimeout(pending.timeout);
            }
            this.pendingRequests.clear();
          },
        },
      });
    });

    try {
      await this.connectPromise;
    } catch (err) {
      this._status = "error";
      this.connectPromise = null;
      throw err;
    }
  }

  /**
   * Disconnect from the IDE
   */
  disconnect(): void {
    if (this.socket) {
      this.socket.end();
      this.socket = null;
    }
    this._status = "disconnected";
  }

  /**
   * Send a request and wait for response
   */
  async sendRequest<T>(method: string, params: any, timeoutMs = 30000): Promise<T> {
    // Ensure connected
    if (this._status !== "connected") {
      await this.connect();
    }

    if (!this.socket) {
      throw new Error(`Not connected to ${this.projectName}`);
    }

    const id = this.nextRequestId++;
    const request = {
      jsonrpc: "2.0",
      id,
      method,
      params,
    };

    return new Promise<T>((resolve, reject) => {
      const timeout = setTimeout(() => {
        this.pendingRequests.delete(id);
        reject(new Error(`Request ${method} timed out after ${timeoutMs}ms`));
      }, timeoutMs);

      this.pendingRequests.set(id, {
        resolve,
        reject,
        method,
        timeout,
      });

      // Send with LSP framing
      const body = JSON.stringify(request);
      const message = `Content-Length: ${Buffer.byteLength(body)}\r\n\r\n${body}`;
      this.socket!.write(message);
    });
  }

  /**
   * Handle incoming data from the socket
   */
  private handleData(data: Uint8Array): void {
    this.inputBuffer += new TextDecoder().decode(data);

    // Process complete messages
    while (true) {
      const headerEnd = this.inputBuffer.indexOf("\r\n\r\n");
      if (headerEnd === -1) break;

      const header = this.inputBuffer.slice(0, headerEnd);
      const contentLengthMatch = header.match(/Content-Length:\s*(\d+)/i);
      if (!contentLengthMatch) {
        log(`Invalid LSP header: ${header}`);
        this.inputBuffer = this.inputBuffer.slice(headerEnd + 4);
        continue;
      }

      const contentLength = parseInt(contentLengthMatch[1], 10);
      const bodyStart = headerEnd + 4;
      const messageEnd = bodyStart + contentLength;

      if (this.inputBuffer.length < messageEnd) {
        // Not enough data yet
        break;
      }

      const body = this.inputBuffer.slice(bodyStart, messageEnd);
      this.inputBuffer = this.inputBuffer.slice(messageEnd);

      try {
        const message = JSON.parse(body);
        this.handleMessage(message);
      } catch (err: any) {
        log(`Failed to parse LSP message: ${err.message}`);
      }
    }
  }

  /**
   * Handle a parsed LSP message
   */
  private handleMessage(message: any): void {
    // Check if it's a response (has id but no method)
    if ("id" in message && !("method" in message)) {
      const pending = this.pendingRequests.get(message.id);
      if (pending) {
        this.pendingRequests.delete(message.id);
        clearTimeout(pending.timeout);

        if ("error" in message) {
          pending.reject(new Error(message.error.message || "Unknown error"));
        } else {
          pending.resolve(message.result);
        }
      } else {
        log(`Received response for unknown request id: ${message.id}`);
      }
    } else {
      // It's a notification or request from the server (unusual for our use case)
      log(`Received server message: ${message.method || "unknown"}`);
    }
  }
}
