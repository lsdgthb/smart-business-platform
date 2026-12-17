export interface ImportPreview {
  rowCount: number
  validRowCount: number
  errorCount: number
  rows: Array<Record<string, string>>
  errors: Array<{ rowNumber: number; columnName: string | null; code: string; message: string }>
}
