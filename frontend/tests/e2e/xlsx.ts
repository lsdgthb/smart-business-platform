import { inflateRawSync } from 'node:zlib'

function u16(buffer: Buffer, offset: number): number {
  return buffer.readUInt16LE(offset)
}

function u32(buffer: Buffer, offset: number): number {
  return buffer.readUInt32LE(offset)
}

/**
 * Reads the XML payloads of the small generated workbook received in acceptance tests. It uses the
 * ZIP central directory so data-descriptor entries remain supported without adding a test parser.
 */
export function xlsxXmlPayloads(bytes: Buffer): string[] {
  const eocd = bytes.lastIndexOf(Buffer.from([0x50, 0x4b, 0x05, 0x06]))
  if (eocd < 0) throw new Error('XLSX end-of-central-directory record is missing.')
  const entries = u16(bytes, eocd + 10)
  let offset = u32(bytes, eocd + 16)
  const payloads: string[] = []

  for (let index = 0; index < entries; index += 1) {
    if (u32(bytes, offset) !== 0x02014b50) throw new Error('XLSX central-directory entry is invalid.')
    const method = u16(bytes, offset + 10)
    const compressedSize = u32(bytes, offset + 20)
    const fileNameLength = u16(bytes, offset + 28)
    const extraLength = u16(bytes, offset + 30)
    const commentLength = u16(bytes, offset + 32)
    const localOffset = u32(bytes, offset + 42)
    const fileName = bytes.subarray(offset + 46, offset + 46 + fileNameLength).toString('utf8')
    offset += 46 + fileNameLength + extraLength + commentLength

    if (!fileName.endsWith('.xml')) continue
    if (u32(bytes, localOffset) !== 0x04034b50) throw new Error('XLSX local entry is invalid.')
    const localNameLength = u16(bytes, localOffset + 26)
    const localExtraLength = u16(bytes, localOffset + 28)
    const dataStart = localOffset + 30 + localNameLength + localExtraLength
    const compressed = bytes.subarray(dataStart, dataStart + compressedSize)
    const data = method === 0 ? compressed : method === 8 ? inflateRawSync(compressed) : null
    if (data === null) throw new Error(`Unsupported XLSX compression method: ${method}.`)
    payloads.push(data.toString('utf8'))
  }

  return payloads
}
