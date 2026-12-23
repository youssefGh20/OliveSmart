import * as React from 'react'
import { cn } from '@/shared/lib/cn'

export const Input = React.forwardRef<
  HTMLInputElement,
  React.InputHTMLAttributes<HTMLInputElement>
>(({ className, ...props }, ref) => (
  <input
    ref={ref}
    className={cn(
      'h-9 w-full rounded-lg border border-[#E2E7DE] bg-white px-3 text-sm text-[#1C261F] placeholder:text-[#748379] disabled:bg-[#F4F7F3] disabled:opacity-60',
      className,
    )}
    {...props}
  />
))
Input.displayName = 'Input'

export const Textarea = React.forwardRef<
  HTMLTextAreaElement,
  React.TextareaHTMLAttributes<HTMLTextAreaElement>
>(({ className, ...props }, ref) => (
  <textarea
    ref={ref}
    className={cn(
      'w-full rounded-lg border border-[#E2E7DE] bg-white px-3 py-2 text-sm text-[#1C261F] placeholder:text-[#748379] disabled:bg-[#F4F7F3] disabled:opacity-60',
      className,
    )}
    {...props}
  />
))
Textarea.displayName = 'Textarea'

export const Select = React.forwardRef<
  HTMLSelectElement,
  React.SelectHTMLAttributes<HTMLSelectElement>
>(({ className, ...props }, ref) => (
  <select
    ref={ref}
    className={cn(
      'h-9 w-full rounded-lg border border-[#E2E7DE] bg-white px-3 text-sm text-[#1C261F] disabled:bg-[#F4F7F3] disabled:opacity-60',
      className,
    )}
    {...props}
  />
))
Select.displayName = 'Select'

export function FormField({
  label,
  htmlFor,
  error,
  hint,
  children,
}: {
  label: string
  htmlFor?: string
  error?: string
  hint?: string
  children: React.ReactNode
}) {
  return (
    <div className="space-y-1.5">
      <label
        htmlFor={htmlFor}
        className="block text-xs font-medium text-[#203D2B]"
      >
        {label}
      </label>
      {children}
      {error ? (
        <p className="text-xs text-[#DC2626]" role="alert">
          {error}
        </p>
      ) : hint ? (
        <p className="text-xs text-[#526156]">{hint}</p>
      ) : null}
    </div>
  )
}
