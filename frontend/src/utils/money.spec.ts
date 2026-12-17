import { describe, expect, it } from 'vitest'

import { formatCents, formatYuanAmount, parseToCents } from './money'

it('displays grouped yuan with exactly two decimal places beyond the safe integer range', () => {
  expect(formatYuanAmount('900719925474099301')).toBe('9,007,199,254,740,993.01')
  expect(formatYuanAmount('35000000')).toBe('350,000.00')
  expect(formatYuanAmount('-12')).toBe('-0.12')
})

describe('parseToCents', () => {
  it('converts yuan and wan decimal strings to exact cents', () => {
    expect(parseToCents('0', 'yuan')).toBe(0n)
    expect(parseToCents('1.23', 'yuan')).toBe(123n)
    expect(parseToCents('1.23', 'wan')).toBe(1_230_000n)
    expect(parseToCents('0.000001', 'wan')).toBe(1n)
  })

  it('rejects values that cannot be represented as whole cents', () => {
    expect(() => parseToCents('0.001', 'yuan')).toThrow()
    expect(() => parseToCents('0.0000001', 'wan')).toThrow()
    expect(() => parseToCents('1.000', 'yuan')).toThrow()
  })

  it('preserves values beyond Number.MAX_SAFE_INTEGER', () => {
    const cents = 9_007_199_254_740_993n

    expect(parseToCents('90071992547409.93', 'yuan')).toBe(cents)
    expect(formatCents(cents, 'yuan')).toBe('90071992547409.93')
  })

  it('rejects malformed, signed, grouped, exponent, and noncanonical input', () => {
    for (const value of [
      '',
      ' ',
      ' 1',
      '1 ',
      '+1',
      '-1',
      '1,000',
      '1e2',
      'NaN',
      'Infinity',
      '01',
      '00.1',
      '.1',
      '1.',
    ]) {
      expect(() => parseToCents(value, 'yuan')).toThrow()
    }
  })
})

describe('formatCents', () => {
  it('formats exact cents without grouping or unnecessary trailing zeroes', () => {
    expect(formatCents(0n, 'yuan')).toBe('0')
    expect(formatCents(1n, 'yuan')).toBe('0.01')
    expect(formatCents(100n, 'yuan')).toBe('1')
    expect(formatCents(123_400n, 'yuan')).toBe('1234')
    expect(formatCents(1n, 'wan')).toBe('0.000001')
    expect(formatCents(1_230_000n, 'wan')).toBe('1.23')
  })

  it('rejects negative cents', () => {
    expect(() => formatCents(-1n, 'yuan')).toThrow()
  })
})
