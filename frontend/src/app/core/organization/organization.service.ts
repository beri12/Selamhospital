import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { SHOWS_OWN_ERRORS } from '../http/api.interceptor';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../shared/models/api.models';
import {
  BillableService, Department, DepartmentType, Facility, FacilityDetails, FacilityType, Location, LocationType,
  OrganizationProfile, PayerCategory, ServiceCategory, Tariff, TariffStatus
} from './organization.models';

/** Client for the organisation service: structure, catalogue and tariffs. */
@Injectable({ providedIn: 'root' })
export class OrganizationService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.apiBase;
  /** The organisation screens show refusals beside the form, so the global notice stays quiet. */
  private readonly context = new HttpContext().set(SHOWS_OWN_ERRORS, true);

  profile(): Observable<OrganizationProfile> {
    return this.get<OrganizationProfile>('/organization');
  }

  saveProfile(profile: Omit<OrganizationProfile, 'organizationId' | 'version'>): Observable<OrganizationProfile> {
    return this.http.put<ApiResponse<OrganizationProfile>>(`${this.base}/organization`, profile, { context: this.context }).pipe(map((r) => r.data));
  }

  facilities(): Observable<Facility[]> {
    return this.get<Facility[]>('/facilities');
  }

  createFacility(body: {
    code: string; name: string; type: FacilityType; parentId: string | null; timeZone?: string; details?: FacilityDetails;
  }): Observable<Facility> {
    return this.post<Facility>('/facilities', body);
  }

  setFacilityActive(id: string, active: boolean): Observable<Facility> {
    return this.post<Facility>(`/facilities/${id}/${active ? 'activate' : 'deactivate'}`, {});
  }

  departments(facilityId: string): Observable<Department[]> {
    return this.get<Department[]>(`/facilities/${facilityId}/departments`);
  }

  createDepartment(facilityId: string, body: { code: string; name: string; type: DepartmentType }): Observable<Department> {
    return this.post<Department>(`/facilities/${facilityId}/departments`, body);
  }

  setDepartmentActive(id: string, active: boolean): Observable<Department> {
    return this.post<Department>(`/departments/${id}/${active ? 'activate' : 'deactivate'}`, {});
  }

  locations(facilityId: string): Observable<Location[]> {
    return this.get<Location[]>(`/facilities/${facilityId}/locations`);
  }

  createLocation(departmentId: string, body: {
    code: string; name: string; type: LocationType; capacity: number | null;
  }): Observable<Location> {
    return this.post<Location>(`/departments/${departmentId}/locations`, body);
  }

  setLocationActive(id: string, active: boolean): Observable<Location> {
    return this.post<Location>(`/locations/${id}/${active ? 'activate' : 'deactivate'}`, {});
  }

  services(): Observable<BillableService[]> {
    return this.get<BillableService[]>('/catalogue/services');
  }

  createService(body: { code: string; name: string; category: ServiceCategory }): Observable<BillableService> {
    return this.post<BillableService>('/catalogue/services', body);
  }

  tariffs(filter: { serviceId?: string; status?: TariffStatus }): Observable<Tariff[]> {
    let params = new HttpParams();
    if (filter.serviceId) params = params.set('serviceId', filter.serviceId);
    if (filter.status) params = params.set('status', filter.status);
    return this.http
      .get<ApiResponse<Tariff[]>>(`${this.base}/catalogue/tariffs`, { params, context: this.context })
      .pipe(map((r) => r.data));
  }

  draftTariff(body: {
    serviceId: string; facilityId: string | null; payerCategory: PayerCategory; amount: string; currency: string;
    effectiveFrom: string; effectiveTo: string | null; reason: string;
  }): Observable<Tariff> {
    return this.post<Tariff>('/catalogue/tariffs', body);
  }

  approveTariff(id: string): Observable<Tariff> {
    return this.post<Tariff>(`/catalogue/tariffs/${id}/approve`, {});
  }

  rejectTariff(id: string, note: string): Observable<Tariff> {
    return this.post<Tariff>(`/catalogue/tariffs/${id}/reject`, { note });
  }

  private get<T>(path: string): Observable<T> {
    return this.http.get<ApiResponse<T>>(`${this.base}${path}`, { context: this.context }).pipe(map((r) => r.data));
  }

  private post<T>(path: string, body: unknown): Observable<T> {
    return this.http.post<ApiResponse<T>>(`${this.base}${path}`, body, { context: this.context }).pipe(map((r) => r.data));
  }
}
