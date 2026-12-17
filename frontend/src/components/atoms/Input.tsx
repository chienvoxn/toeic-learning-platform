import * as React from 'react';
import { cn } from '@/lib/utils';

export interface InputProps extends React.InputHTMLAttributes<HTMLInputElement> {
  error?: string;
  label?: string;
}

export const Input = React.forwardRef<HTMLInputElement, InputProps>(
  ({ className, type = 'text', error, label, id, ...props }, ref) => {
    const inputId = id || (label ? label.toLowerCase().replace(/\s+/g, '-') : undefined);

    return (
      <div className="w-full space-y-1.5">
        {label && (
          <label htmlFor={inputId} className="block text-sm font-bold text-foreground">
            {label}
          </label>
        )}
        <input
          id={inputId}
          type={type}
          className={cn(
            'flex h-10 w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground placeholder:text-muted-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:bg-primary-surface/25 disabled:cursor-not-allowed disabled:opacity-50 disabled:bg-muted transition-colors motion-reduce:transition-none',
            error && 'border border-destructive-foreground bg-destructive/40 focus-visible:ring-ring',
            className
          )}
          ref={ref}
          aria-invalid={Boolean(error)}
          {...props}
        />
        {error && (
          <p
            className="inline-block rounded-sm border border-destructive-foreground/20 bg-destructive px-2 py-0.5 text-xs font-semibold text-destructive-foreground"
            role="alert"
          >
            {error}
          </p>
        )}
      </div>
    );
  }
);
Input.displayName = 'Input';
