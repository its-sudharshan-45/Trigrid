import axios from 'axios';
import { useAuthStore } from '../stores/authStore';
import { useOrganizationStore } from '../stores/organizationStore';

const baseURL = import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080/api';

export const apiClient = axios.create({
  baseURL,
  headers: {
    'Content-Type': 'application/json',
  },
  withCredentials: true,
});

apiClient.interceptors.request.use((config) => {
  const accessToken = useAuthStore.getState().accessToken;
  if (accessToken !== null) {
    config.headers.set('Authorization', `Bearer ${accessToken}`);
  }
  const activeOrganizationId = useOrganizationStore.getState().activeOrganizationId;
  if (activeOrganizationId !== null) {
    config.headers.set('X-Organization-Id', activeOrganizationId);
  }
  return config;
});

apiClient.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (axios.isAxiosError(error) && error.response?.status === 401) {
      // Tokens live only in memory. Clearing the session makes protected routes redirect to login.
      useAuthStore.getState().clearSession();
      useOrganizationStore.getState().clearOrganizations();
    }
    return Promise.reject(error);
  },
);
