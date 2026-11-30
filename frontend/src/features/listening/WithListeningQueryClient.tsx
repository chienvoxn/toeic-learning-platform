import { ReactNode, useContext, useState } from 'react';
import {
  QueryClient,
  QueryClientContext,
  QueryClientProvider,
} from '@tanstack/react-query';

function createFallbackQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
      },
    },
  });
}

export function WithListeningQueryClient({ children }: { children: ReactNode }) {
  const existingClient = useContext(QueryClientContext);
  const [fallbackClient] = useState(createFallbackQueryClient);

  if (existingClient) {
    return <>{children}</>;
  }

  return (
    <QueryClientProvider client={fallbackClient}>{children}</QueryClientProvider>
  );
}
