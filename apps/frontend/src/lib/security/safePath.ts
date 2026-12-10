const MAX_PATH_LENGTH = 1024;
const PLACEHOLDER_ORIGIN = "http://placeholder.invalid";

function hasControlChar(value: string): boolean {
  for (let i = 0; i < value.length; i++) {
    const code = value.charCodeAt(i);
    if (code <= 0x1f || code === 0x7f) {
      return true;
    }
  }
  return false;
}

/**
 * Validates and normalizes an application-relative path. Rejects control characters (such as tabs or newlines
 * stripped by WHATWG URL parsing), overly long targets, protocol-relative URLs, backslashes, and external origins.
 */
export function safeRelativePath(value: string | null | undefined): string | null {
  if (!value || value.length > MAX_PATH_LENGTH || hasControlChar(value)) {
    return null;
  }
  if (!value.startsWith("/") || value.startsWith("//") || value.startsWith("/\\")) {
    return null;
  }
  try {
    const parsed = new URL(value, PLACEHOLDER_ORIGIN);
    if (parsed.origin !== PLACEHOLDER_ORIGIN) {
      return null;
    }
    const normalized = parsed.pathname + parsed.search + parsed.hash;
    if (!normalized.startsWith("/") || normalized.startsWith("//") || normalized.startsWith("/\\")) {
      return null;
    }
    return normalized;
  } catch {
    return null;
  }
}
