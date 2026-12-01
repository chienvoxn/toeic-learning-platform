export const MAX_DICTATION_INPUT_LENGTH = 2000;

export type DictationTokenStatus = 'match' | 'missing' | 'extra';

export interface DictationDiffToken {
  text: string;
  status: DictationTokenStatus;
}

export interface DictationSegmentResult {
  matchedCount: number;
  expectedCount: number;
  extraCount: number;
  /** null when expectedCount === 0 (segment is skipped from weighted average) */
  accuracy: number | null;
  tokens: DictationDiffToken[];
}

export interface DictationSummary {
  totalMatched: number;
  totalExpected: number;
  scoredSegments: number;
  /** null when totalExpected === 0 */
  weightedAccuracy: number | null;
}

const CURLY_APOSTROPHE_RE = /[\u2018\u2019\u201A\u201B\u2032\u2035\uFF07]/g;
const DASH_RE = /[-\u2013\u2014]/g;
const NON_WORD_RE = /[^\p{L}\p{N}'\s]/gu;
const EDGE_APOSTROPHE_RE = /^'+|'+$/g;

/**
 * Normalize text for Dictation comparison:
 * 1. NFKC
 * 2. locale-independent lowercase
 * 3. curly apostrophes -> '
 * 4. -, –, — -> space
 * 5. non-[\p{L}\p{N}'\s] -> single space (unicode flag)
 * 6. strip leading/trailing ' on each token, keep internal '
 * 7. collapse whitespace & trim
 */
export function normalizeDictationText(input: string): string {
  const step1 = input.normalize('NFKC');
  const step2 = step1.toLowerCase();
  const step3 = step2.replace(CURLY_APOSTROPHE_RE, "'");
  const step4 = step3.replace(DASH_RE, ' ');
  const step5 = step4.replace(NON_WORD_RE, ' ');
  const tokens = step5
    .split(/\s+/)
    .map((token) => token.replace(EDGE_APOSTROPHE_RE, ''))
    .filter((token) => token.length > 0);
  return tokens.join(' ');
}

export function tokenizeDictation(normalized: string): string[] {
  if (!normalized) {
    return [];
  }
  return normalized.split(' ').filter((token) => token.length > 0);
}

/**
 * 3-state LCS diff (match / missing / extra).
 * Deterministic tie-breaking: backtrack prefers `missing` before `extra`.
 */
export function diffDictationTokens(
  expectedRaw: string,
  actualRaw: string
): DictationSegmentResult {
  const clampedActual =
    actualRaw.length > MAX_DICTATION_INPUT_LENGTH
      ? actualRaw.slice(0, MAX_DICTATION_INPUT_LENGTH)
      : actualRaw;

  const expectedTokens = tokenizeDictation(normalizeDictationText(expectedRaw));
  const actualTokens = tokenizeDictation(normalizeDictationText(clampedActual));

  const m = expectedTokens.length;
  const n = actualTokens.length;

  const dp: number[][] = Array.from({ length: m + 1 }, () =>
    new Array<number>(n + 1).fill(0)
  );

  for (let i = m - 1; i >= 0; i -= 1) {
    for (let j = n - 1; j >= 0; j -= 1) {
      if (expectedTokens[i] === actualTokens[j]) {
        dp[i][j] = 1 + dp[i + 1][j + 1];
      } else {
        dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
  }

  const tokens: DictationDiffToken[] = [];
  let i = 0;
  let j = 0;
  let matchedCount = 0;
  let extraCount = 0;

  while (i < m && j < n) {
    if (expectedTokens[i] === actualTokens[j]) {
      tokens.push({ text: expectedTokens[i], status: 'match' });
      matchedCount += 1;
      i += 1;
      j += 1;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      tokens.push({ text: expectedTokens[i], status: 'missing' });
      i += 1;
    } else {
      tokens.push({ text: actualTokens[j], status: 'extra' });
      extraCount += 1;
      j += 1;
    }
  }

  while (i < m) {
    tokens.push({ text: expectedTokens[i], status: 'missing' });
    i += 1;
  }

  while (j < n) {
    tokens.push({ text: actualTokens[j], status: 'extra' });
    extraCount += 1;
    j += 1;
  }

  return {
    matchedCount,
    expectedCount: m,
    extraCount,
    accuracy: m === 0 ? null : matchedCount / m,
    tokens,
  };
}

export function computeDictationSummary(
  results: readonly DictationSegmentResult[]
): DictationSummary {
  let totalMatched = 0;
  let totalExpected = 0;
  let scoredSegments = 0;

  for (const result of results) {
    if (result.expectedCount === 0) {
      continue;
    }
    totalMatched += result.matchedCount;
    totalExpected += result.expectedCount;
    scoredSegments += 1;
  }

  return {
    totalMatched,
    totalExpected,
    scoredSegments,
    weightedAccuracy: totalExpected === 0 ? null : totalMatched / totalExpected,
  };
}
