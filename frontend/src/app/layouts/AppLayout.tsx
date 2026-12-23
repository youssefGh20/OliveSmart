import * as React from 'react'
import { NavLink, Outlet, useLocation } from 'react-router-dom'
import {
  AlertTriangle,
  BarChart3,
  Cpu,
  Database,
  LayoutDashboard,
  LogOut,
  Map as MapIcon,
  Menu,
  Satellite,
  Users,
  X,
} from 'lucide-react'
import { useAuth } from '@/features/auth/providers/AuthProvider'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import { AreaSelector } from '@/shared/components/Selectors'
import { StatusBadge } from '@/shared/components/StatusBadge'
import { Button } from '@/shared/components/ui/Button'
import { cn } from '@/shared/lib/cn'
import type { RoleName } from '@/shared/types/domain'

export interface NavItem {
  to: string
  label: string
  icon: React.ComponentType<{ className?: string }>
  allowedRoles?: RoleName[]
}

export const NAV_ITEMS: NavItem[] = [
  { to: '/', label: 'Tableau de bord', icon: LayoutDashboard },
  { to: '/map', label: 'Cartographie', icon: MapIcon },
  { to: '/datasets', label: 'Jeux de données', icon: Database },
  { to: '/analyses', label: 'Analyses', icon: Cpu },
  { to: '/models', label: 'Comparaison des modèles', icon: BarChart3 },
  { to: '/alerts', label: 'Alertes', icon: AlertTriangle },
  { to: '/users', label: 'Utilisateurs', icon: Users, allowedRoles: ['ADMIN'] },
]

export function getVisibleNavItems(roles: RoleName[]): NavItem[] {
  return NAV_ITEMS.filter(
    (item) => !item.allowedRoles || item.allowedRoles.some((r) => roles.includes(r)),
  )
}

export function AppSidebar({
  mobileOpen,
  onCloseMobile,
}: {
  mobileOpen: boolean
  onCloseMobile: () => void
}) {
  const { profile } = useAuth()
  const visibleItems = getVisibleNavItems(profile?.roles ?? [])

  const navContent = (
    <div className="flex h-full flex-col bg-[#203D2B] text-white">
      <div className="flex h-16 shrink-0 items-center justify-between border-b border-white/10 px-5">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-[#426B45] text-white">
            <Satellite className="h-4 w-4" />
          </div>
          <div>
            <div className="text-sm font-semibold tracking-tight">OliveSmart</div>
            <div className="text-[11px] text-[#CBDAC8]">Sentinel-2 · Recherche</div>
          </div>
        </div>
        <button
          type="button"
          onClick={onCloseMobile}
          aria-label="Fermer la navigation"
          className="rounded-md p-1 text-[#CBDAC8] hover:bg-white/10 lg:hidden"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      <nav
        aria-label="Navigation principale"
        className="flex-1 space-y-1 overflow-y-auto px-3 py-4"
      >
        {visibleItems.map((item) => {
          const Icon = item.icon
          return (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.to === '/'}
              onClick={onCloseMobile}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-3 rounded-lg px-3 py-2.5 text-sm font-medium transition-colors',
                  isActive
                    ? 'bg-[#426B45] text-white shadow-xs'
                    : 'text-[#DCE5D9] hover:bg-white/10 hover:text-white',
                )
              }
            >
              <Icon className="h-4 w-4 shrink-0" />
              <span className="truncate">{item.label}</span>
            </NavLink>
          )
        })}
      </nav>

      <div className="shrink-0 border-t border-white/10 px-4 py-3 text-[11px] text-[#CBDAC8]">
        Passerelle API sécurisée · OAuth2 PKCE
      </div>
    </div>
  )

  return (
    <>
      <aside className="sticky top-0 hidden h-screen w-64 shrink-0 lg:flex lg:flex-col">
        {navContent}
      </aside>
      {mobileOpen ? (
        <div className="fixed inset-0 z-40 flex lg:hidden">
          <div
            className="fixed inset-0 bg-black/40"
            onClick={onCloseMobile}
            aria-hidden="true"
          />
          <aside className="relative z-50 flex h-full w-64 flex-col">{navContent}</aside>
        </div>
      ) : null}
    </>
  )
}

export function AppHeader({ onOpenMobile }: { onOpenMobile: () => void }) {
  const { profile, logout } = useAuth()
  const { areas, selectedAreaId, setSelectedAreaId, isLoadingAreas } = useWorkspace()
  const location = useLocation()

  const activeNav = NAV_ITEMS.find((item) =>
    item.to === '/' ? location.pathname === '/' : location.pathname.startsWith(item.to),
  )

  return (
    <header className="sticky top-0 z-30 flex min-h-16 flex-wrap items-center justify-between gap-3 border-b border-[#E2E7DE] bg-white/95 px-4 py-2 shadow-[0_1px_2px_rgba(32,61,43,0.04)] backdrop-blur-xs lg:px-6">
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={onOpenMobile}
          aria-label="Ouvrir le menu"
          className="rounded-lg border border-[#E2E7DE] p-2 text-[#1C261F] hover:bg-[#F4F7F3] lg:hidden"
        >
          <Menu className="h-4 w-4" />
        </button>
        <div className="text-sm font-semibold text-[#203D2B]">
          {activeNav?.label ?? 'OliveSmart'}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-3">
        <div className="w-52">
          <AreaSelector
            id="header-area-selector"
            areas={areas}
            value={selectedAreaId}
            onChange={setSelectedAreaId}
            disabled={isLoadingAreas}
          />
        </div>

        {profile ? (
          <div className="hidden items-center gap-2 border-l border-[#E2E7DE] pl-3 sm:flex">
            <div className="text-right">
              <div className="text-xs font-semibold text-[#1C261F]">
                {profile.firstName} {profile.lastName}
              </div>
              <div className="flex justify-end gap-1">
                {profile.roles.map((role) => (
                  <StatusBadge key={role} status={role} kind="role" />
                ))}
              </div>
            </div>
          </div>
        ) : null}

        <Button
          type="button"
          variant="outline"
          size="sm"
          onClick={() => void logout()}
        >
          <LogOut className="h-3.5 w-3.5" />
          <span className="hidden sm:inline">Déconnexion</span>
        </Button>
      </div>
    </header>
  )
}

export function AppLayout() {
  const [mobileOpen, setMobileOpen] = React.useState(false)

  return (
    <div className="flex min-h-screen bg-[#F7F8F5]">
      <AppSidebar mobileOpen={mobileOpen} onCloseMobile={() => setMobileOpen(false)} />
      <div className="flex min-w-0 flex-1 flex-col">
        <AppHeader onOpenMobile={() => setMobileOpen(true)} />
        <main className="mx-auto w-full max-w-[1440px] flex-1 px-4 py-6 lg:px-8">
          <Outlet />
        </main>
      </div>
    </div>
  )
}
