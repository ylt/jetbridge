console.error("[jetbridge] Module loading...");
import { readdir, readFile } from "fs/promises";
import { join } from "path";
import { homedir } from "os";
console.error("[jetbridge] Imports done");

interface PortInfo {
  port: number;
  projectPath: string;
  projectName: string;
  pid: number;
}

// Parse LSP header to get content length
function parseContentLength(header: string): number {
  const match = header.match(/Content-Length:\s*(\d+)/i);
  return match ? parseInt(match[1], 10) : 0;
}

// Convert file:// URI to filesystem path
function uriToPath(uri: string): string {
  if (uri.startsWith("file://")) {
    let path = decodeURIComponent(uri.slice(7));
    // Handle Windows: file:///C:/... -> C:/...
    if (path.match(/^\/[A-Za-z]:\//)) {
      path = path.slice(1);
    }
    return path;
  }
  return uri;
}

// Normalize path for comparison (handle Windows backslashes)
function normalizePath(path: string): string {
  return path.replace(/\\/g, "/").toLowerCase();
}

// Find best matching server for a project path
async function findServer(rootPath: string): Promise<PortInfo | null> {
  const registryDir = join(homedir(), ".jetbridge");
  const files = await readdir(registryDir).catch(() => []);

  const normalizedRoot = normalizePath(rootPath);
  let bestMatch: PortInfo | null = null;
  let longestPath = 0;

  for (const file of files) {
    if (!file.endsWith(".json")) continue;

    try {
      const content = await readFile(join(registryDir, file), "utf-8");
      const info: PortInfo = JSON.parse(content);
      const normalizedProject = normalizePath(info.projectPath);

      // Check if rootPath starts with this project path
      if (normalizedRoot.startsWith(normalizedProject) && normalizedProject.length > longestPath) {
        bestMatch = info;
        longestPath = normalizedProject.length;
      }
    } catch {
      // Skip invalid files
    }
  }

  return bestMatch;
}

// Read one complete LSP message from a reader
async function readLspMessage(
  reader: ReadableStreamDefaultReader<Uint8Array>
): Promise<{ raw: Uint8Array; json: any; overflow: Uint8Array }> {
  let buffer = new Uint8Array(0);

  // Helper to append to buffer
  const appendToBuffer = (chunk: Uint8Array) => {
    const newBuffer = new Uint8Array(buffer.length + chunk.length);
    newBuffer.set(buffer);
    newBuffer.set(chunk, buffer.length);
    buffer = newBuffer;
  };

  // Read until we have the header separator
  const headerSeparator = new TextEncoder().encode("\r\n\r\n");

  while (true) {
    // Check if we have the header separator
    const headerEndIndex = findSubarray(buffer, headerSeparator);
    if (headerEndIndex !== -1) {
      break;
    }

    const { value, done } = await reader.read();
    if (done) {
      throw new Error("EOF while reading LSP header");
    }
    appendToBuffer(value);
  }

  // Parse header
  const headerEndIndex = findSubarray(buffer, headerSeparator);
  const headerBytes = buffer.slice(0, headerEndIndex);
  const header = new TextDecoder().decode(headerBytes);
  const contentLength = parseContentLength(header);

  if (contentLength === 0) {
    throw new Error("Invalid Content-Length in LSP header");
  }

  // Calculate where body starts
  const bodyStartIndex = headerEndIndex + 4; // After \r\n\r\n

  // Read until we have the complete body
  while (buffer.length < bodyStartIndex + contentLength) {
    const { value, done } = await reader.read();
    if (done) {
      throw new Error("EOF while reading LSP body");
    }
    appendToBuffer(value);
  }

  // Extract the complete message
  const messageEnd = bodyStartIndex + contentLength;
  const raw = buffer.slice(0, messageEnd);
  const bodyBytes = buffer.slice(bodyStartIndex, messageEnd);
  const json = JSON.parse(new TextDecoder().decode(bodyBytes));

  // Return any overflow bytes
  const overflow = buffer.slice(messageEnd);

  return { raw, json, overflow };
}

// Find subarray index (like indexOf for arrays)
function findSubarray(haystack: Uint8Array, needle: Uint8Array): number {
  outer: for (let i = 0; i <= haystack.length - needle.length; i++) {
    for (let j = 0; j < needle.length; j++) {
      if (haystack[i + j] !== needle[j]) {
        continue outer;
      }
    }
    return i;
  }
  return -1;
}

async function main() {
  // Set up stderr for logging (won't interfere with LSP on stdout)
  const log = (msg: string) => console.error(`[jetbridge] ${msg}`);

  log("Starting JetBridge client broker...");

  let reader: ReadableStreamDefaultReader<Uint8Array>;
  try {
    log("Getting stdin stream...");
    reader = Bun.stdin.stream().getReader();
    log("Got stdin reader");
  } catch (err: any) {
    log(`Failed to get stdin: ${err.message}`);
    process.exit(1);
  }

  // 1. Read the initialize message
  log("Waiting for initialize message...");
  let initResult;
  try {
    initResult = await readLspMessage(reader);
  } catch (err: any) {
    log(`Failed to read initialize message: ${err.message}`);
    process.exit(1);
  }
  const initMsg = initResult.json;

  if (initMsg.method !== "initialize") {
    log(`Expected 'initialize' method, got: ${initMsg.method}`);
    process.exit(1);
  }

  // 2. Extract rootUri/rootPath
  const rootUri = initMsg.params?.rootUri || initMsg.params?.rootPath;
  if (!rootUri) {
    log("No rootUri or rootPath in initialize params");
    process.exit(1);
  }

  const rootPath = uriToPath(rootUri);
  log(`Root path: ${rootPath}`);

  // 3. Find matching server
  const server = await findServer(rootPath);
  if (!server) {
    log(`No JetBridge server found for: ${rootPath}`);
    log("Make sure the IDE has the project open and JetBridge plugin is running.");
    process.exit(1);
  }

  log(`Found server for '${server.projectName}' on port ${server.port}`);

  // 4. Connect to server
  log(`Connecting to localhost:${server.port}...`);

  const socket = await Bun.connect({
    hostname: "localhost",
    port: server.port,
    socket: {
      open() {
        log("Connected to JetBridge server");
      },
      data(_, data) {
        // Forward server responses to stdout
        process.stdout.write(data);
      },
      error(_, error) {
        log(`Socket error: ${error.message}`);
        process.exit(1);
      },
      close() {
        log("Server connection closed");
        process.exit(0);
      },
    },
  });

  // 5. Forward the initialize message
  log("Forwarding initialize message...");
  socket.write(initResult.raw);

  // If there was overflow from reading initialize, forward it too
  if (initResult.overflow.length > 0) {
    socket.write(initResult.overflow);
  }

  // 6. Bridge remaining stdin to socket
  log("Bridging stdin <-> TCP...");

  // Read stdin in background, forward to socket
  (async () => {
    while (true) {
      const { value, done } = await reader.read();
      if (done) {
        log("stdin closed, keeping socket open for responses");
        break;
      }
      socket.write(value);
    }
  })();

  // Keep process alive - socket close handler will exit
  await new Promise(() => {});
}

main().catch((err) => {
  console.error(`[jetbridge] Fatal error: ${err.message}`);
  process.exit(1);
});
