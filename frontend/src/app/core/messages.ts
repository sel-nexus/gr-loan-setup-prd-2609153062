/** Share the exact access message without introducing other feature catalogs. */
export const MSG_02 = 'You do not have access to Loan transactions. Contact your team lead.';
/** Describe a public field or transaction message. */
export interface ApiMessage { code: string; field?: string | null; text: string; }
/** Carry safe API failures without retaining the raw transport response. */
export interface ApiFailure { status: number; correlationId?: string; messages: ApiMessage[]; }
