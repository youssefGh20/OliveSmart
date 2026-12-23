import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {
  DatasetSelector,
  YearWeekSelector,
} from '@/shared/components/Selectors'
import { TimeSeriesChart } from '@/shared/components/TimeSeriesChart'
import { computeOliveWeekStart } from '@/shared/lib/format'
import { vegetationColor } from '@/shared/constants/scientific'
import type { DatasetSummary } from '@/shared/types/domain'

describe('Dataset Selection, Map Filters & Missing Observation Display', () => {
  it('filters READY datasets when onlyReady=true and emits selection changes', async () => {
    const user = userEvent.setup()
    const onChange = vi.fn()
    const datasets: DatasetSummary[] = [
      {
        id: '1fbe60a3-1301-45be-8da6-b7ada8743f0b',
        areaId: '00000000-0000-4000-8000-000000000001',
        status: 'READY',
        rows: 2904979,
        validRows: 2128814,
        pixels: 11173,
        fromYear: 2020,
        toYear: 2024,
        sha256: 'abc123456789',
      },
      {
        id: '22222222-2222-4000-8000-222222222222',
        areaId: '00000000-0000-4000-8000-000000000001',
        status: 'IMPORTING',
        rows: 0,
        validRows: 0,
        pixels: 0,
        fromYear: 2024,
        toYear: 2024,
        sha256: null,
      },
    ]

    render(
      <DatasetSelector
        datasets={datasets}
        value=""
        onChange={onChange}
        onlyReady
      />,
    )

    const select = screen.getByLabelText('Jeu de données')
    expect(select.querySelectorAll('option')).toHaveLength(1)
    await user.selectOptions(select, '1fbe60a3-1301-45be-8da6-b7ada8743f0b')
    expect(onChange).toHaveBeenCalledWith('1fbe60a3-1301-45be-8da6-b7ada8743f0b')
  })

  it('respects non-ISO 52-week calendar (week 16 of 2024 = 2024-04-15) and map filter bounds', async () => {
    expect(computeOliveWeekStart(2024, 1)).toBe('2024-01-01')
    expect(computeOliveWeekStart(2024, 16)).toBe('2024-04-15')

    const user = userEvent.setup()
    const onYearChange = vi.fn()
    const onWeekChange = vi.fn()

    render(
      <YearWeekSelector
        years={[2023, 2024]}
        year={2024}
        week={16}
        minWeek={6}
        maxWeek={52}
        onYearChange={onYearChange}
        onWeekChange={onWeekChange}
      />,
    )

    const weekSelect = screen.getByLabelText(/Semaine/i)
    expect(weekSelect.querySelectorAll('option')).toHaveLength(47) // weeks 6..52
    await user.selectOptions(weekSelect, '20')
    expect(onWeekChange).toHaveBeenCalledWith(20)
  })

  it('never replaces missing/null observations with zero in color ramps or charts', () => {
    expect(vegetationColor(null, 'ndvi')).toBe('#94A3B8')
    expect(vegetationColor(undefined, 'savi')).toBe('#94A3B8')

    render(
      <TimeSeriesChart
        data={[
          { label: '2024-S15', ndvi: null },
          { label: '2024-S16', ndvi: null },
        ]}
      />,
    )

    expect(
      screen.getByText(/les observations masquées ne sont pas remplacées par zéro/i),
    ).toBeInTheDocument()
  })
})
