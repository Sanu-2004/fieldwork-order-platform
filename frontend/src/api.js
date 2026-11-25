export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

export async function api(path, { method = 'GET', token, body, key, signal } = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = 'Bearer ' + token;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (key) headers['Idempotency-Key'] = key;

  let response;
  try {
    response = await fetch(path, {
      method, headers, signal,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch (error) {
    if (error.name === 'AbortError') throw error;
    throw new ApiError(0, 'The store is temporarily unavailable. Try again shortly.');
  }
  const payload = response.headers.get('content-type')?.includes('json')
    ? await response.json()
    : undefined;
  if (!response.ok) {
    if (token && response.status === 401 && typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent(sessionExpiredEvent, { detail: token }));
    }
    const fieldErrors = Object.values(payload?.fields ?? {});
    const fallback = {
      400: 'Check your entries and try again.',
      401: 'Sign in to continue.',
      403: 'Your account does not have access to this action.',
      404: 'This item could not be found.',
    }[response.status] ?? 'The request could not be completed. Try again shortly.';
    throw new ApiError(response.status, fieldErrors.join(' ') || payload?.detail || fallback);
  }
  return payload;
}

export function pathWithQuery(path, params) {
  const query = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== '') query.set(key, value);
  });
  return query.size ? path + '?' + query : path;
}
export const sessionExpiredEvent = 'fieldwork:session-expired';
