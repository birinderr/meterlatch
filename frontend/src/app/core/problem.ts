import { HttpErrorResponse } from '@angular/common/http';
import { TimeoutError } from 'rxjs';
import { ApiError } from './models';

export interface Problem {
  message: string;
  /** The API could not be reached or cannot serve requests right now. */
  unavailable: boolean;
  /** The session is no longer accepted. */
  unauthorized: boolean;
}

export function toProblem(error: unknown, subject = 'The live demo'): Problem {
  if (error instanceof TimeoutError) {
    return {
      message: `${subject} took too long to answer.`,
      unavailable: true,
      unauthorized: false,
    };
  }
  if (error instanceof HttpErrorResponse) {
    const body = error.error as Partial<ApiError> | null;
    return {
      message:
        error.status === 0
          ? `${subject} cannot be reached right now.`
          : (body?.message ?? `${subject} returned an error.`),
      unavailable: error.status === 0 || error.status >= 502,
      unauthorized: error.status === 401,
    };
  }
  return {
    message: 'Something went wrong in the browser.',
    unavailable: false,
    unauthorized: false,
  };
}
