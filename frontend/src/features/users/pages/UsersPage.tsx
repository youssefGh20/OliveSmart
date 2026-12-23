import * as React from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { MapPinPlus, Shield, Trash2, UserPlus } from 'lucide-react'
import {
  createUser,
  grantUserArea,
  listUsers,
  revokeUserArea,
  updateUserRoles,
  updateUserStatus,
} from '@/features/users/api/usersApi'
import { useWorkspace } from '@/app/providers/WorkspaceContext'
import { ConfirmDialog } from '@/shared/components/ConfirmDialog'
import { DataTable, type ColumnDef } from '@/shared/components/DataTable'
import {
  ErrorState,
  LoadingSkeleton,
  PageHeader,
} from '@/shared/components/Feedback'
import { StatusBadge } from '@/shared/components/StatusBadge'
import { Button } from '@/shared/components/ui/Button'
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/shared/components/ui/Card'
import { FormField, Input } from '@/shared/components/ui/FormControls'
import { ROLE_LABELS } from '@/shared/constants/scientific'
import { formatDateTime, shortId } from '@/shared/lib/format'
import type { RoleName, UserProfile } from '@/shared/types/domain'

const ALL_ROLES: RoleName[] = ['ADMIN', 'AGRONOME', 'LECTEUR']
const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const createUserSchema = z.object({
  firstName: z.string().trim().min(1, 'Prénom obligatoire.').max(100),
  lastName: z.string().trim().min(1, 'Nom obligatoire.').max(100),
  email: z.string().trim().email('Adresse e-mail invalide.').max(255),
  password: z
    .string()
    .min(12, 'Le mot de passe doit contenir au moins 12 caractères.')
    .max(72, 'Le mot de passe ne doit pas dépasser 72 caractères.'),
  roles: z
    .array(z.enum(['ADMIN', 'AGRONOME', 'LECTEUR']))
    .min(1, 'Sélectionnez au moins un rôle.'),
})

type CreateUserFormValues = z.infer<typeof createUserSchema>

export function UsersPage() {
  const queryClient = useQueryClient()
  const { areas } = useWorkspace()

  const [page, setPage] = React.useState(0)
  const [selectedUserId, setSelectedUserId] = React.useState<string | null>(null)
  const [areaIdInput, setAreaIdInput] = React.useState('')
  const [areaInputError, setAreaInputError] = React.useState<string | null>(null)
  const [editedRoles, setEditedRoles] = React.useState<RoleName[]>([])

  const [pendingConfirm, setPendingConfirm] = React.useState<{
    title: string
    description: string
    destructive?: boolean
    action: () => void
  } | null>(null)

  const usersQuery = useQuery({
    queryKey: ['admin-users', page],
    queryFn: () => listUsers(page, 20),
  })

  const users = usersQuery.data?.items ?? []
  const selectedUser = users.find((u) => u.id === selectedUserId) ?? null

  React.useEffect(() => {
    if (selectedUser) {
      setEditedRoles([...selectedUser.roles])
      setAreaInputError(null)
    }
  }, [selectedUser])

  const createForm = useForm<CreateUserFormValues>({
    resolver: zodResolver(createUserSchema),
    defaultValues: {
      firstName: '',
      lastName: '',
      email: '',
      password: '',
      roles: ['LECTEUR'],
    },
  })

  const createMutation = useMutation({
    mutationFn: createUser,
    onSuccess: (created) => {
      createForm.reset({
        firstName: '',
        lastName: '',
        email: '',
        password: '',
        roles: ['LECTEUR'],
      })
      setSelectedUserId(created.id)
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] })
    },
  })

  const rolesMutation = useMutation({
    mutationFn: ({ userId, roles }: { userId: string; roles: RoleName[] }) =>
      updateUserRoles(userId, { roles }),
    onSuccess: () => {
      setPendingConfirm(null)
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] })
    },
  })

  const statusMutation = useMutation({
    mutationFn: ({ userId, enabled }: { userId: string; enabled: boolean }) =>
      updateUserStatus(userId, { enabled }),
    onSuccess: () => {
      setPendingConfirm(null)
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] })
    },
  })

  const grantAreaMutation = useMutation({
    mutationFn: ({ userId, areaId }: { userId: string; areaId: string }) =>
      grantUserArea(userId, areaId),
    onSuccess: () => {
      setAreaIdInput('')
      setAreaInputError(null)
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] })
    },
  })

  const revokeAreaMutation = useMutation({
    mutationFn: ({ userId, areaId }: { userId: string; areaId: string }) =>
      revokeUserArea(userId, areaId),
    onSuccess: () => {
      setPendingConfirm(null)
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] })
    },
  })

  function toggleCreateRole(role: RoleName) {
    const current = createForm.getValues('roles')
    const next = current.includes(role)
      ? current.filter((r) => r !== role)
      : [...current, role]
    createForm.setValue('roles', next, { shouldValidate: true })
  }

  function toggleEditedRole(role: RoleName) {
    setEditedRoles((prev) =>
      prev.includes(role) ? prev.filter((r) => r !== role) : [...prev, role],
    )
  }

  function handleGrantAreaSubmit(e: React.FormEvent) {
    e.preventDefault()
    if (!selectedUser) return
    const trimmed = areaIdInput.trim()
    if (!UUID_REGEX.test(trimmed)) {
      setAreaInputError('Veuillez saisir un UUID de zone d’étude valide.')
      return
    }
    setAreaInputError(null)
    grantAreaMutation.mutate({ userId: selectedUser.id, areaId: trimmed })
  }

  const columns: ColumnDef<UserProfile>[] = [
    {
      key: 'name',
      header: 'Utilisateur',
      render: (u) => (
        <div>
          <div className="font-medium text-[#1C261F]">
            {u.firstName} {u.lastName}
          </div>
          <div className="text-xs text-[#526156]">{u.email}</div>
        </div>
      ),
    },
    {
      key: 'roles',
      header: 'Rôles',
      render: (u) => (
        <div className="flex flex-wrap gap-1">
          {u.roles.map((r) => (
            <StatusBadge key={r} status={r} kind="role" />
          ))}
        </div>
      ),
    },
    {
      key: 'areas',
      header: 'Zones autorisées',
      align: 'right',
      render: (u) => u.areaIds.length,
    },
    {
      key: 'status',
      header: 'Compte',
      render: (u) => (
        <StatusBadge status={u.enabled ? 'ACTIVE' : 'DISABLED'} kind="account" />
      ),
    },
    {
      key: 'created',
      header: 'Créé le',
      render: (u) => formatDateTime(u.createdAt),
    },
  ]

  return (
    <div className="space-y-6">
      <PageHeader
        title="Gestion des utilisateurs et droits d’accès"
        description="Administration réservée au rôle ADMIN. L’attribution d’une zone d’étude est vérifiée côté serveur auprès d’Observation Service. (La création de nouvelles zones n’est pas exposée par l’API actuelle.)"
      />

      <div className="grid gap-6 lg:grid-cols-12">
        {/* Create user card */}
        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle>Créer un compte utilisateur</CardTitle>
              <CardDescription>
                Le mot de passe est chiffré côté serveur (BCrypt) et n’est jamais renvoyé.
              </CardDescription>
            </div>
            <UserPlus className="h-4 w-4 text-[#426B45]" />
          </CardHeader>
          <CardContent>
            <form
              onSubmit={createForm.handleSubmit((v) => createMutation.mutate(v))}
              className="space-y-3"
              noValidate
            >
              <div className="grid gap-3 sm:grid-cols-2">
                <FormField
                  label="Prénom"
                  htmlFor="new-first"
                  error={createForm.formState.errors.firstName?.message}
                >
                  <Input id="new-first" {...createForm.register('firstName')} />
                </FormField>
                <FormField
                  label="Nom"
                  htmlFor="new-last"
                  error={createForm.formState.errors.lastName?.message}
                >
                  <Input id="new-last" {...createForm.register('lastName')} />
                </FormField>
              </div>

              <FormField
                label="Adresse e-mail"
                htmlFor="new-email"
                error={createForm.formState.errors.email?.message}
              >
                <Input
                  id="new-email"
                  type="email"
                  autoComplete="off"
                  {...createForm.register('email')}
                />
              </FormField>

              <FormField
                label="Mot de passe initial"
                htmlFor="new-password"
                error={createForm.formState.errors.password?.message}
                hint="12 à 72 caractères, conforme à la politique Auth Service."
              >
                <Input
                  id="new-password"
                  type="password"
                  autoComplete="new-password"
                  {...createForm.register('password')}
                />
              </FormField>

              <FormField
                label="Rôles attribués"
                error={createForm.formState.errors.roles?.message}
              >
                <div className="flex flex-wrap gap-2 pt-1">
                  {ALL_ROLES.map((role) => {
                    const checked = createForm.watch('roles').includes(role)
                    return (
                      <label
                        key={role}
                        className="inline-flex cursor-pointer items-center gap-1.5 rounded-lg border border-[#E2E7DE] px-2.5 py-1.5 text-xs"
                      >
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={() => toggleCreateRole(role)}
                          className="accent-[#426B45]"
                        />
                        <span>{ROLE_LABELS[role]}</span>
                      </label>
                    )
                  })}
                </div>
              </FormField>

              {createMutation.error ? (
                <ErrorState
                  error={createMutation.error}
                  title="Création du compte refusée"
                />
              ) : null}

              <Button type="submit" disabled={createMutation.isPending}>
                <UserPlus className="h-4 w-4" />
                {createMutation.isPending ? 'Création…' : 'Créer l’utilisateur'}
              </Button>
            </form>
          </CardContent>
        </Card>

        {/* Users table & detail management */}
        <div className="space-y-4 lg:col-span-7">
          {usersQuery.isLoading ? (
            <LoadingSkeleton rows={5} />
          ) : usersQuery.error ? (
            <ErrorState
              error={usersQuery.error}
              onRetry={() => void usersQuery.refetch()}
            />
          ) : (
            <>
              <DataTable
                columns={columns}
                rows={users}
                getRowKey={(u) => u.id}
                selectedKey={selectedUserId}
                onRowClick={(u) => setSelectedUserId(u.id)}
                emptyMessage="Aucun utilisateur trouvé."
              />
              {usersQuery.data && usersQuery.data.totalPages > 1 ? (
                <div className="flex items-center justify-between text-xs text-[#526156]">
                  <span>
                    Page {usersQuery.data.page + 1} / {usersQuery.data.totalPages} (
                    {usersQuery.data.totalElements} compte(s))
                  </span>
                  <div className="flex gap-2">
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={page === 0}
                      onClick={() => setPage((p) => Math.max(0, p - 1))}
                    >
                      Précédent
                    </Button>
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={page + 1 >= usersQuery.data.totalPages}
                      onClick={() => setPage((p) => p + 1)}
                    >
                      Suivant
                    </Button>
                  </div>
                </div>
              ) : null}
            </>
          )}

          {selectedUser ? (
            <Card>
              <CardHeader>
                <div>
                  <CardTitle>
                    {selectedUser.firstName} {selectedUser.lastName}
                  </CardTitle>
                  <CardDescription>{selectedUser.email}</CardDescription>
                </div>
                <Button
                  type="button"
                  size="sm"
                  variant={selectedUser.enabled ? 'danger' : 'primary'}
                  onClick={() =>
                    setPendingConfirm({
                      title: selectedUser.enabled
                        ? 'Désactiver ce compte ?'
                        : 'Réactiver ce compte ?',
                      description: selectedUser.enabled
                        ? `La désactivation révoquera les autorisations actives de ${selectedUser.email}. Le dernier administrateur actif ne peut pas être désactivé.`
                        : `Le compte ${selectedUser.email} pourra de nouveau s’authentifier.`,
                      destructive: selectedUser.enabled,
                      action: () =>
                        statusMutation.mutate({
                          userId: selectedUser.id,
                          enabled: !selectedUser.enabled,
                        }),
                    })
                  }
                >
                  {selectedUser.enabled ? 'Désactiver le compte' : 'Activer le compte'}
                </Button>
              </CardHeader>

              <CardContent className="space-y-5 text-xs">
                {/* Role editing */}
                <div className="space-y-2">
                  <div className="flex items-center gap-1.5 font-semibold text-[#203D2B]">
                    <Shield className="h-4 w-4 text-[#426B45]" />
                    <span>Rôles du compte</span>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    {ALL_ROLES.map((role) => (
                      <label
                        key={role}
                        className="inline-flex cursor-pointer items-center gap-1.5 rounded-lg border border-[#E2E7DE] px-2.5 py-1.5"
                      >
                        <input
                          type="checkbox"
                          checked={editedRoles.includes(role)}
                          onChange={() => toggleEditedRole(role)}
                          className="accent-[#426B45]"
                        />
                        <span>{ROLE_LABELS[role]}</span>
                      </label>
                    ))}
                    <Button
                      type="button"
                      size="sm"
                      variant="secondary"
                      disabled={editedRoles.length === 0 || rolesMutation.isPending}
                      onClick={() =>
                        setPendingConfirm({
                          title: 'Modifier les rôles ?',
                          description: `Attribuer les rôles [${editedRoles.join(', ')}] à ${selectedUser.email} ?`,
                          action: () =>
                            rolesMutation.mutate({
                              userId: selectedUser.id,
                              roles: editedRoles,
                            }),
                        })
                      }
                    >
                      Enregistrer les rôles
                    </Button>
                  </div>
                  {rolesMutation.error ? (
                    <ErrorState error={rolesMutation.error} />
                  ) : null}
                  {statusMutation.error ? (
                    <ErrorState error={statusMutation.error} />
                  ) : null}
                </div>

                {/* Study area grants */}
                <div className="space-y-3 border-t border-[#E2E7DE] pt-4">
                  <div className="flex items-center gap-1.5 font-semibold text-[#203D2B]">
                    <MapPinPlus className="h-4 w-4 text-[#426B45]" />
                    <span>Accès aux zones d’étude ({selectedUser.areaIds.length})</span>
                  </div>

                  {selectedUser.areaIds.length === 0 ? (
                    <p className="text-[#526156]">
                      Aucune zone d’étude accordée à cet utilisateur.
                    </p>
                  ) : (
                    <ul className="space-y-1.5">
                      {selectedUser.areaIds.map((aid) => {
                        const known = areas.find((a) => a.id === aid)
                        return (
                          <li
                            key={aid}
                            className="flex items-center justify-between gap-2 rounded-lg border border-[#E2E7DE] bg-[#F7F8F5] px-3 py-2"
                          >
                            <div>
                              <span className="font-medium text-[#1C261F]">
                                {known ? known.name : shortId(aid)}
                              </span>
                              <span className="ml-2 font-mono text-[11px] text-[#526156]">
                                {aid}
                              </span>
                            </div>
                            <Button
                              type="button"
                              size="sm"
                              variant="ghost"
                              onClick={() =>
                                setPendingConfirm({
                                  title: 'Révoquer l’accès à cette zone ?',
                                  description: `Retirer l’accès de ${selectedUser.email} à la zone ${known?.name ?? aid} ?`,
                                  destructive: true,
                                  action: () =>
                                    revokeAreaMutation.mutate({
                                      userId: selectedUser.id,
                                      areaId: aid,
                                    }),
                                })
                              }
                            >
                              <Trash2 className="h-3.5 w-3.5 text-[#DC2626]" />
                              Révoquer
                            </Button>
                          </li>
                        )
                      })}
                    </ul>
                  )}

                  <form
                    onSubmit={handleGrantAreaSubmit}
                    className="flex flex-wrap items-start gap-2"
                  >
                    <div className="min-w-[260px] flex-1">
                      <Input
                        aria-label="UUID de la zone d’étude à accorder"
                        placeholder="UUID de zone (ex. 00000000-0000-4000-8000-000000000001)"
                        value={areaIdInput}
                        onChange={(e) => setAreaIdInput(e.target.value)}
                      />
                      {areaInputError ? (
                        <p className="mt-1 text-xs text-[#DC2626]">{areaInputError}</p>
                      ) : null}
                    </div>
                    <Button
                      type="submit"
                      size="sm"
                      disabled={grantAreaMutation.isPending}
                    >
                      Accorder la zone
                    </Button>
                  </form>

                  {grantAreaMutation.error ? (
                    <ErrorState
                      error={grantAreaMutation.error}
                      title="Attribution de zone refusée"
                    />
                  ) : null}
                  {revokeAreaMutation.error ? (
                    <ErrorState
                      error={revokeAreaMutation.error}
                      title="Révocation impossible"
                    />
                  ) : null}
                </div>
              </CardContent>
            </Card>
          ) : null}
        </div>
      </div>

      <ConfirmDialog
        open={Boolean(pendingConfirm)}
        onOpenChange={(open) => {
          if (!open) setPendingConfirm(null)
        }}
        title={pendingConfirm?.title ?? ''}
        description={pendingConfirm?.description ?? ''}
        destructive={pendingConfirm?.destructive}
        loading={
          rolesMutation.isPending ||
          statusMutation.isPending ||
          revokeAreaMutation.isPending
        }
        onConfirm={() => pendingConfirm?.action()}
      />
    </div>
  )
}
