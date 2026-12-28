const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1']);

/**
 * Curl examples talk to the API a customer's server would call.
 * Locally that is port 8080. A hosted site is expected to serve `/api` on the same origin.
 */
export function publicApiBaseUrl(
  location: Pick<Location, 'hostname' | 'origin'> = window.location,
): string {
  if (LOCAL_HOSTS.has(location.hostname)) {
    return 'http://localhost:8080';
  }
  return location.origin;
}
