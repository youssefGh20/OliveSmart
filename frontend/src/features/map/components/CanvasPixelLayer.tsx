import * as React from 'react'
import L from 'leaflet'
import { useMap, useMapEvents } from 'react-leaflet'
import { vegetationColor } from '@/shared/constants/scientific'
import type {
  AnalysisGeoJsonFeature,
  ObservationGeoJsonFeature,
} from '@/shared/types/domain'
import type { MapMode } from '@/features/map/hooks/useProgressiveMapLoader'

export type ObservationLayerKey = 'ndvi' | 'ndre' | 'ndwi' | 'savi' | 'validity'
export type AnalysisLayerKey =
  | 'priority'
  | 'consensus'
  | 'abstentions'
  | `detector:${string}`

export interface SelectedMapPixel {
  pixelId: string
  sourcePixelId: string | null
  longitude: number
  latitude: number
  observationFeature?: ObservationGeoJsonFeature
  analysisFeature?: AnalysisGeoJsonFeature
}

function colorForObservation(
  feature: ObservationGeoJsonFeature,
  layer: ObservationLayerKey,
): string {
  const p = feature.properties
  if (layer === 'validity') {
    return p.valid ? '#426B45' : '#94A3B8'
  }
  if (!p.valid) {
    return '#94A3B8'
  }
  return vegetationColor(p[layer], layer)
}

function colorForAnalysis(
  feature: AnalysisGeoJsonFeature,
  layer: AnalysisLayerKey,
): string {
  const p = feature.properties
  if (!p.evaluable) {
    return layer === 'abstentions' ? '#475569' : '#94A3B8'
  }
  if (layer === 'abstentions') {
    return '#CBDAC8'
  }
  if (layer === 'priority') {
    if (p.priority === 'SUSTAINED_PRIORITY') return '#DC2626'
    if ((p.consensus ?? 0) >= 3) return '#D97706'
    return '#426B45'
  }
  if (layer === 'consensus') {
    const votes = p.consensus ?? 0
    if (votes >= 5) return '#DC2626'
    if (votes >= 3) return '#D97706'
    if (votes >= 1) return '#8BA86B'
    return '#426B45'
  }
  if (layer.startsWith('detector:')) {
    const detectorId = layer.slice('detector:'.length)
    const entry = p.scores?.[detectorId]
    if (!entry || entry.flagged === null || entry.flagged === undefined) {
      return '#94A3B8'
    }
    return entry.flagged ? '#DC2626' : '#426B45'
  }
  return '#426B45'
}

/**
 * Renders up to 11,173+ Sentinel-2 pixel centroids smoothly onto a single Leaflet Canvas
 * renderer (avoiding thousands of DOM nodes), adds a metric scale bar, and supports
 * viewport bbox filtering, fit-to-study-area recentering, and pixel selection.
 */
export function CanvasPixelLayer({
  mode,
  observationFeatures,
  analysisFeatures,
  observationLayer,
  analysisLayer,
  selectedPixelId,
  fitKey,
  fitRequestNonce,
  useViewportBbox,
  onSelectPixel,
  onViewportBboxChange,
}: {
  mode: MapMode
  observationFeatures: ObservationGeoJsonFeature[]
  analysisFeatures: AnalysisGeoJsonFeature[]
  observationLayer: ObservationLayerKey
  analysisLayer: AnalysisLayerKey
  selectedPixelId: string | null
  fitKey: string
  fitRequestNonce: number
  useViewportBbox: boolean
  onSelectPixel: (pixel: SelectedMapPixel) => void
  onViewportBboxChange: (bbox: string) => void
}) {
  const map = useMap()
  const canvasRendererRef = React.useRef<L.Canvas | null>(null)
  const layerGroupRef = React.useRef<L.LayerGroup | null>(null)
  const fittedKeyRef = React.useRef<string>('')
  const studyAreaBoundsRef = React.useRef<L.LatLngBounds | null>(null)
  const lastLoadedBoundsRef = React.useRef<L.LatLngBounds | null>(null)
  const debounceRef = React.useRef<number | null>(null)

  const emitBbox = React.useCallback(() => {
    const bounds = map.getBounds()
    const west = Math.max(-180, bounds.getWest()).toFixed(5)
    const south = Math.max(-90, bounds.getSouth()).toFixed(5)
    const east = Math.min(180, bounds.getEast()).toFixed(5)
    const north = Math.min(90, bounds.getNorth()).toFixed(5)
    onViewportBboxChange(`${west},${south},${east},${north}`)
  }, [map, onViewportBboxChange])

  useMapEvents({
    moveend: () => {
      if (debounceRef.current) {
        window.clearTimeout(debounceRef.current)
      }
      debounceRef.current = window.setTimeout(emitBbox, 260)
    },
  })

  // Initialize Canvas renderer, layer group, and metric Leaflet scale bar once.
  React.useEffect(() => {
    const renderer = L.canvas({ padding: 0.5 })
    const group = L.layerGroup().addTo(map)
    const scaleControl = L.control
      .scale({ imperial: false, metric: true, position: 'bottomleft' })
      .addTo(map)

    canvasRendererRef.current = renderer
    layerGroupRef.current = group

    return () => {
      if (debounceRef.current) {
        window.clearTimeout(debounceRef.current)
      }
      scaleControl.remove()
      group.remove()
      canvasRendererRef.current = null
      layerGroupRef.current = null
    }
  }, [map])

  // Reset stored study-area bounds whenever the study area / dataset / analysis changes.
  React.useEffect(() => {
    studyAreaBoundsRef.current = null
  }, [fitKey])

  // Handle explicit "Fit to study area" button clicks.
  React.useEffect(() => {
    if (fitRequestNonce === 0) return
    const targetBounds = studyAreaBoundsRef.current ?? lastLoadedBoundsRef.current
    if (targetBounds && targetBounds.isValid()) {
      map.fitBounds(targetBounds, { padding: [24, 24], maxZoom: 14 })
    }
  }, [fitRequestNonce, map])

  React.useEffect(() => {
    const group = layerGroupRef.current
    const renderer = canvasRendererRef.current
    if (!group || !renderer) return

    group.clearLayers()

    const bounds = L.latLngBounds([])
    const zoom = map.getZoom()
    const baseRadius = zoom >= 15 ? 4.5 : zoom >= 13 ? 3.2 : 2.3

    if (mode === 'observations') {
      for (const feature of observationFeatures) {
        const [lon, lat] = feature.geometry.coordinates
        const isSelected = feature.id === selectedPixelId
        const color = colorForObservation(feature, observationLayer)
        bounds.extend([lat, lon])

        const marker = L.circleMarker([lat, lon], {
          renderer,
          radius: isSelected ? baseRadius + 2.5 : baseRadius,
          fillColor: color,
          color: isSelected ? '#203D2B' : color,
          weight: isSelected ? 2 : 0.5,
          fillOpacity: feature.properties.valid ? 0.88 : 0.55,
        })
        marker.on('click', () => {
          onSelectPixel({
            pixelId: feature.properties.pixelId,
            sourcePixelId: feature.properties.sourcePixelId,
            longitude: lon,
            latitude: lat,
            observationFeature: feature,
          })
        })
        marker.addTo(group)
      }
    } else {
      for (const feature of analysisFeatures) {
        const [lon, lat] = feature.geometry.coordinates
        const isSelected = feature.id === selectedPixelId
        const color = colorForAnalysis(feature, analysisLayer)
        const isPriority = feature.properties.priority === 'SUSTAINED_PRIORITY'
        bounds.extend([lat, lon])

        const marker = L.circleMarker([lat, lon], {
          renderer,
          radius: isSelected
            ? baseRadius + 2.5
            : isPriority && analysisLayer === 'priority'
              ? baseRadius + 0.8
              : baseRadius,
          fillColor: color,
          color: isSelected ? '#203D2B' : color,
          weight: isSelected ? 2 : 0.5,
          fillOpacity: feature.properties.evaluable ? 0.9 : 0.55,
        })
        marker.on('click', () => {
          onSelectPixel({
            pixelId: feature.properties.pixelId,
            sourcePixelId: null,
            longitude: lon,
            latitude: lat,
            analysisFeature: feature,
          })
        })
        marker.addTo(group)
      }
    }

    if (bounds.isValid()) {
      lastLoadedBoundsRef.current = bounds
      if (!useViewportBbox) {
        studyAreaBoundsRef.current = bounds
      }
      // Fit map view once per study-area/dataset context using actual backend coordinates.
      if (fittedKeyRef.current !== fitKey) {
        fittedKeyRef.current = fitKey
        map.fitBounds(bounds, { padding: [24, 24], maxZoom: 14 })
      }
    }
  }, [
    map,
    mode,
    observationFeatures,
    analysisFeatures,
    observationLayer,
    analysisLayer,
    selectedPixelId,
    fitKey,
    useViewportBbox,
    onSelectPixel,
  ])

  return null
}
