import {
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'

export interface TimeSeriesDataPoint {
  label: string
  ndvi: number | null
  ndre?: number | null
  ndwi?: number | null
  savi?: number | null
  ndviPredicted?: number | null
}

/**
 * Renders vegetation index time series using connectNulls={false} so missing or masked
 * observations appear explicitly as visual gaps rather than fabricated zeros.
 */
export function TimeSeriesChart({
  data,
  showSecondaryIndices = false,
  showPrediction = false,
  height = 240,
}: {
  data: TimeSeriesDataPoint[]
  showSecondaryIndices?: boolean
  showPrediction?: boolean
  height?: number
}) {
  const hasAnyValue = data.some(
    (d) =>
      d.ndvi !== null ||
      (showPrediction && d.ndviPredicted !== null && d.ndviPredicted !== undefined),
  )

  if (data.length === 0 || !hasAnyValue) {
    return (
      <div className="flex h-48 items-center justify-center rounded-lg border border-dashed border-[#CBDAC8] bg-[#F7F8F5] px-4 text-center text-xs text-[#526156]">
        Aucune mesure valide disponible sur la période sélectionnée (les observations masquées ne
        sont pas remplacées par zéro).
      </div>
    )
  }

  return (
    <div style={{ width: '100%', height }}>
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={data} margin={{ top: 8, right: 12, left: -12, bottom: 4 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="#E2E7DE" />
          <XAxis
            dataKey="label"
            tick={{ fontSize: 11, fill: '#526156' }}
            minTickGap={24}
          />
          <YAxis
            tick={{ fontSize: 11, fill: '#526156' }}
            domain={['auto', 'auto']}
            width={44}
          />
          <Tooltip
            formatter={(value: unknown) =>
              typeof value === 'number' ? value.toFixed(4) : 'Indisponible'
            }
            contentStyle={{
              backgroundColor: '#FFFFFF',
              borderColor: '#E2E7DE',
              borderRadius: '8px',
              fontSize: '12px',
            }}
          />
          <Legend wrapperStyle={{ fontSize: '12px' }} />
          <Line
            type="monotone"
            dataKey="ndvi"
            name="NDVI observé"
            stroke="#426B45"
            strokeWidth={2}
            dot={{ r: 2 }}
            connectNulls={false}
          />
          {showPrediction ? (
            <Line
              type="monotone"
              dataKey="ndviPredicted"
              name="NDVI prédit (XGBoost + météo)"
              stroke="#203D2B"
              strokeWidth={1.75}
              strokeDasharray="4 4"
              dot={false}
              connectNulls={false}
            />
          ) : null}
          {showSecondaryIndices ? (
            <>
              <Line
                type="monotone"
                dataKey="ndre"
                name="NDRE"
                stroke="#D97706"
                strokeWidth={1.5}
                dot={false}
                connectNulls={false}
              />
              <Line
                type="monotone"
                dataKey="ndwi"
                name="NDWI"
                stroke="#0369A1"
                strokeWidth={1.5}
                dot={false}
                connectNulls={false}
              />
              <Line
                type="monotone"
                dataKey="savi"
                name="SAVI"
                stroke="#65A30D"
                strokeWidth={1.5}
                dot={false}
                connectNulls={false}
              />
            </>
          ) : null}
        </LineChart>
      </ResponsiveContainer>
    </div>
  )
}
