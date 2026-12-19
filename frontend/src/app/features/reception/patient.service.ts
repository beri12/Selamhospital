import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '../../../environments/environment';
import {
  ApiResponse,
  DuplicateCandidate,
  PageResponse,
  Patient
} from '../../shared/models/api.models';

export interface RegisterPatientRequest {
  firstName: string;
  middleName?: string;
  lastName: string;
  dateOfBirth?: string;
  dateOfBirthEstimated: boolean;
  sex?: string;
  phone?: string;
  email?: string;
  nationalIdentifier?: string;
  preferredLanguage?: string;
  primaryFacilityId?: string;
  consentToShareAcrossBranches: boolean;
  consentToSms: boolean;
}

@Injectable({ providedIn: 'root' })
export class PatientService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBase}/patients`;

  register(request: RegisterPatientRequest, acceptPossibleDuplicate = false): Observable<Patient> {
    const params = new HttpParams().set('acceptPossibleDuplicate', acceptPossibleDuplicate);
    return this.http
      .post<ApiResponse<Patient>>(this.base, request, { params })
      .pipe(map((r) => r.data));
  }

  /** Called as the form is filled in, so the receptionist sees a match before saving. */
  checkDuplicates(request: RegisterPatientRequest): Observable<DuplicateCandidate[]> {
    return this.http
      .post<ApiResponse<DuplicateCandidate[]>>(`${this.base}/duplicate-check`, request)
      .pipe(map((r) => r.data));
  }

  search(term: string, page = 0, size = 20): Observable<PageResponse<Patient>> {
    const params = new HttpParams().set('term', term).set('page', page).set('size', size);
    return this.http
      .get<ApiResponse<PageResponse<Patient>>>(`${this.base}/search`, { params })
      .pipe(map((r) => r.data));
  }

  findById(patientId: string): Observable<Patient> {
    return this.http
      .get<ApiResponse<Patient>>(`${this.base}/${patientId}`)
      .pipe(map((r) => r.data));
  }
}
