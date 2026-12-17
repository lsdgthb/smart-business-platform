export type MoneyUnit = 'yuan' | 'wan'

type MoneyUnitConfig = {
  centsPerUnit: bigint
  maximumFractionDigits: number
}

const DECIMAL_PATTERN = /^(?:0|[1-9]\d*)(?:\.\d+)?$/

const MONEY_UNITS: Record<MoneyUnit, MoneyUnitConfig> = {
  yuan: {
    centsPerUnit: 100n,
    maximumFractionDigits: 2,
  },
  wan: {
    centsPerUnit: 1_000_000n,
    maximumFractionDigits: 6,
  },
}

export function parseToCents(value: string, unit: MoneyUnit): bigint {
  if (typeof value !== 'string' || !DECIMAL_PATTERN.test(value)) {
    throw new Error('金额必须是非负、无前导零的普通十进制字符串')
  }

  const config = MONEY_UNITS[unit]
  const [integerPart, fractionalPart = ''] = value.split('.')
  if (fractionalPart.length > config.maximumFractionDigits) {
    throw new Error('金额的小数位数超过单位允许的精度')
  }

  const fractionalCents = fractionalPart === ''
    ? 0n
    : BigInt(fractionalPart.padEnd(config.maximumFractionDigits, '0'))

  return BigInt(integerPart) * config.centsPerUnit + fractionalCents
}

export function formatCents(cents: bigint, unit: MoneyUnit): string {
  if (cents < 0n) {
    throw new Error('金额分值不能为负数')
  }

  const config = MONEY_UNITS[unit]
  const integerPart = cents / config.centsPerUnit
  const fractionalCents = cents % config.centsPerUnit
  if (fractionalCents === 0n) {
    return integerPart.toString()
  }

  const fractionalPart = fractionalCents
    .toString()
    .padStart(config.maximumFractionDigits, '0')
    .replace(/0+$/, '')
  return `${integerPart}.${fractionalPart}`
}

const groupedYuan = new Intl.NumberFormat('en-US', { useGrouping: true })

export function formatYuanAmount(value: string): string {
  const cents = BigInt(value)
  const magnitude = cents < 0n ? -cents : cents
  return `${cents < 0n ? '-' : ''}${groupedYuan.format(magnitude / 100n)}.${(magnitude % 100n).toString().padStart(2, '0')}`
}
