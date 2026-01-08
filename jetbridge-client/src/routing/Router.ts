/**
 * Request Router
 * Routes LSP requests to the appropriate IDE based on file URI
 */

import type { ConnectionManager } from "../connections/ConnectionManager";
import { uriToPath, wslToWindows, windowsToWsl, pathToUri, log } from "../util/paths";
import {
  ResponseError,
  ErrorCodes,
  type Hover,
  type Location,
  type DocumentSymbol,
  type SymbolInformation,
  type TextDocumentPositionParams,
  type ReferenceParams,
  type DocumentSymbolParams,
  type WorkspaceSymbolParams,
  type CallHierarchyPrepareParams,
  type CallHierarchyItem,
  type CallHierarchyIncomingCallsParams,
  type CallHierarchyIncomingCall,
  type CallHierarchyOutgoingCallsParams,
  type CallHierarchyOutgoingCall,
} from "vscode-languageserver";

export class Router {
  constructor(private connectionManager: ConnectionManager) {}

  /**
   * Extract file URI from various LSP request params
   */
  private extractFileUri(params: any): string | null {
    // Most text document requests
    if (params?.textDocument?.uri) {
      return params.textDocument.uri;
    }
    return null;
  }

  /**
   * Convert a WSL URI to Windows URI for sending to IDE
   */
  private wslUriToWindowsUri(uri: string): string {
    const path = uriToPath(uri);
    const windowsPath = wslToWindows(path);
    return pathToUri(windowsPath);
  }

  /**
   * Convert a Windows URI to WSL URI for returning to client
   */
  private windowsUriToWslUri(uri: string): string {
    const path = uriToPath(uri);
    const wslPath = windowsToWsl(path);
    return pathToUri(wslPath);
  }

  /**
   * Convert URIs in Location objects from Windows to WSL
   */
  private convertLocationUris(result: any): any {
    if (!result) return result;

    if (Array.isArray(result)) {
      return result.map(item => this.convertLocationUris(item));
    }

    if (result.uri) {
      return { ...result, uri: this.windowsUriToWslUri(result.uri) };
    }

    if (result.location?.uri) {
      return {
        ...result,
        location: { ...result.location, uri: this.windowsUriToWslUri(result.location.uri) }
      };
    }

    return result;
  }

  /**
   * Route a text document request to the appropriate IDE
   */
  private async routeTextDocumentRequest<T>(
    method: string,
    params: any
  ): Promise<T | null> {
    const uri = this.extractFileUri(params);
    if (!uri) {
      log(`No URI found in params for ${method}`);
      return null;
    }

    const filePath = uriToPath(uri);
    const connection = this.connectionManager.findForFile(filePath);

    if (!connection) {
      log(`No IDE found for file: ${filePath}`);
      return null;
    }

    log(`Routing ${method} to ${connection.projectName}`);

    // Convert WSL URI to Windows URI for the IDE
    const windowsUri = this.wslUriToWindowsUri(uri);
    const convertedParams = {
      ...params,
      textDocument: { ...params.textDocument, uri: windowsUri }
    };

    try {
      const result = await connection.sendRequest<T>(method, convertedParams);
      log(`Response from ${connection.projectName} for ${method}: ${JSON.stringify(result).slice(0, 500)}`);
      // Convert Windows URIs back to WSL URIs in the response
      return this.convertLocationUris(result) as T;
    } catch (err: any) {
      log(`Error from ${connection.projectName}: ${err.message}`);
      throw new ResponseError(ErrorCodes.InternalError, err.message);
    }
  }

  /**
   * Handle textDocument/hover
   */
  async hover(params: TextDocumentPositionParams): Promise<Hover | null> {
    return this.routeTextDocumentRequest<Hover>("textDocument/hover", params);
  }

  /**
   * Handle textDocument/definition
   */
  async definition(params: TextDocumentPositionParams): Promise<Location | Location[] | null> {
    return this.routeTextDocumentRequest<Location | Location[]>("textDocument/definition", params);
  }

  /**
   * Handle textDocument/references
   */
  async references(params: ReferenceParams): Promise<Location[] | null> {
    return this.routeTextDocumentRequest<Location[]>("textDocument/references", params);
  }

  /**
   * Handle textDocument/implementation
   */
  async implementation(params: TextDocumentPositionParams): Promise<Location | Location[] | null> {
    return this.routeTextDocumentRequest<Location | Location[]>("textDocument/implementation", params);
  }

  /**
   * Handle textDocument/documentSymbol
   */
  async documentSymbol(params: DocumentSymbolParams): Promise<DocumentSymbol[] | SymbolInformation[] | null> {
    return this.routeTextDocumentRequest<DocumentSymbol[] | SymbolInformation[]>(
      "textDocument/documentSymbol",
      params
    );
  }

  /**
   * Handle workspace/symbol - aggregates from all IDEs
   */
  async workspaceSymbol(params: WorkspaceSymbolParams): Promise<SymbolInformation[]> {
    log(`Routing workspace/symbol query="${params.query}" to all ${this.connectionManager.size} IDE(s)`);

    const results = await this.connectionManager.aggregateFromAll<SymbolInformation[]>(
      "workspace/symbol",
      params
    );

    log(`workspace/symbol got ${results.length} result arrays, total ${results.flat().length} symbols`);

    // Flatten results from all IDEs and convert URIs
    return results.flat().map(symbol => this.convertLocationUris(symbol));
  }

  /**
   * Handle textDocument/prepareCallHierarchy
   */
  async prepareCallHierarchy(params: CallHierarchyPrepareParams): Promise<CallHierarchyItem[] | null> {
    return this.routeTextDocumentRequest<CallHierarchyItem[]>("textDocument/prepareCallHierarchy", params);
  }

  /**
   * Handle callHierarchy/incomingCalls
   */
  async incomingCalls(params: CallHierarchyIncomingCallsParams): Promise<CallHierarchyIncomingCall[] | null> {
    // Convert the item's URI from WSL to Windows
    const item = params.item;
    const windowsUri = this.wslUriToWindowsUri(item.uri);
    const convertedItem = { ...item, uri: windowsUri };

    // Also convert the data field if it contains a URI
    if (convertedItem.data?.uri) {
      convertedItem.data = { ...convertedItem.data, uri: windowsUri };
    }

    const filePath = uriToPath(item.uri);
    const connection = this.connectionManager.findForFile(filePath);

    if (!connection) {
      log(`No IDE found for callHierarchy item: ${filePath}`);
      return null;
    }

    log(`Routing callHierarchy/incomingCalls to ${connection.projectName}`);

    try {
      const result = await connection.sendRequest<CallHierarchyIncomingCall[]>(
        "callHierarchy/incomingCalls",
        { item: convertedItem }
      );
      log(`Response from ${connection.projectName} for incomingCalls: ${JSON.stringify(result).slice(0, 500)}`);
      // Convert URIs in the response
      return result?.map(call => ({
        ...call,
        from: this.convertLocationUris(call.from)
      })) ?? null;
    } catch (err: any) {
      log(`Error from ${connection.projectName}: ${err.message}`);
      throw new ResponseError(ErrorCodes.InternalError, err.message);
    }
  }

  /**
   * Handle callHierarchy/outgoingCalls
   */
  async outgoingCalls(params: CallHierarchyOutgoingCallsParams): Promise<CallHierarchyOutgoingCall[] | null> {
    // Convert the item's URI from WSL to Windows
    const item = params.item;
    const windowsUri = this.wslUriToWindowsUri(item.uri);
    const convertedItem = { ...item, uri: windowsUri };

    // Also convert the data field if it contains a URI
    if (convertedItem.data?.uri) {
      convertedItem.data = { ...convertedItem.data, uri: windowsUri };
    }

    const filePath = uriToPath(item.uri);
    const connection = this.connectionManager.findForFile(filePath);

    if (!connection) {
      log(`No IDE found for callHierarchy item: ${filePath}`);
      return null;
    }

    log(`Routing callHierarchy/outgoingCalls to ${connection.projectName}`);

    try {
      const result = await connection.sendRequest<CallHierarchyOutgoingCall[]>(
        "callHierarchy/outgoingCalls",
        { item: convertedItem }
      );
      log(`Response from ${connection.projectName} for outgoingCalls: ${JSON.stringify(result).slice(0, 500)}`);
      // Convert URIs in the response
      return result?.map(call => ({
        ...call,
        to: this.convertLocationUris(call.to)
      })) ?? null;
    } catch (err: any) {
      log(`Error from ${connection.projectName}: ${err.message}`);
      throw new ResponseError(ErrorCodes.InternalError, err.message);
    }
  }
}
