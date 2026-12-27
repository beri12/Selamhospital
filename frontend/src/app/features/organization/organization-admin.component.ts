import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import { FacilityDirectory } from '../../core/organization/facility-directory.service';
import {
  DEPARTMENT_TYPES, Department, FACILITY_TYPES, Facility, LOCATION_TYPES, Location, label
} from '../../core/organization/organization.models';
import { OrganizationService } from '../../core/organization/organization.service';

const ORGANIZATION_WIDE = ['ORG_ADMIN', 'SUPER_ADMIN'];

/**
 * The organisation's structure: its profile, hospitals and branches, their
 * departments, and the rooms and counters inside them. What a user can change
 * here follows the same rules the organisation service enforces; the buttons
 * are hidden for convenience, not for security.
 */
@Component({
    changeDetection: ChangeDetectionStrategy.Eager,
    selector: 'selam-organization-admin',
    imports: [CommonModule, ReactiveFormsModule],
    template: `
    <div class="flex flex-col gap-6 max-w-6xl">
      <h1 class="font-display text-2xl font-bold">Organisation</h1>

      @if (error()) {
        <p role="alert" class="text-sm text-critical bg-danger-soft border border-danger/30 rounded-field px-3 py-2">
          {{ error() }}
        </p>
      }

      <!-- Profile -->
      <section class="bg-white border border-line rounded-card p-6 flex flex-col gap-4">
        <h2 class="text-base font-bold">Profile</h2>
        @if (organizationWide) {
          <form [formGroup]="profileForm" (ngSubmit)="saveProfile()" class="grid grid-cols-1 md:grid-cols-3 gap-4">
            <label class="flex flex-col gap-1.5 md:col-span-2">
              <span class="text-xs font-semibold text-slate">Legal name</span>
              <input formControlName="legalName" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Display name</span>
              <input formControlName="displayName" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Country code</span>
              <input formControlName="countryCode" maxlength="2" class="min-h-[40px] px-3 border border-line rounded-field uppercase" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Currency</span>
              <input formControlName="defaultCurrency" maxlength="3" class="min-h-[40px] px-3 border border-line rounded-field uppercase" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Time zone</span>
              <input formControlName="timeZone" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Tax identifier</span>
              <input formControlName="taxIdentifier" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Phone</span>
              <input formControlName="phone" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Email</span>
              <input formControlName="email" type="email" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <div class="md:col-span-3 flex justify-end items-center gap-3">
              @if (profileSaved()) { <span role="status" class="text-sm text-verified">Saved</span> }
              <button type="submit" [disabled]="busy()"
                      class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
                Save profile
              </button>
            </div>
          </form>
        } @else if (profileMissing()) {
          <p class="text-sm text-slate">The organisation administrator has not set up the profile yet.</p>
        } @else {
          <p class="text-sm text-slate">
            {{ profileForm.value.legalName }} · {{ profileForm.value.countryCode }} · {{ profileForm.value.defaultCurrency }}
            · {{ profileForm.value.timeZone }}
          </p>
        }
      </section>

      <!-- Facilities -->
      <section class="bg-white border border-line rounded-card p-6 flex flex-col gap-4">
        <h2 class="text-base font-bold">Facilities</h2>

        @if (facilities().length === 0) {
          <p class="text-sm text-slate">No facilities are registered yet.</p>
        } @else {
          <div class="overflow-x-auto">
            <table class="w-full min-w-[720px] text-sm border-collapse">
              <thead>
                <tr class="text-left text-xs text-mute border-b border-line">
                  <th class="py-2 pr-3">Name</th><th class="py-2 pr-3">Code</th><th class="py-2 pr-3">Type</th>
                  <th class="py-2 pr-3">Under</th><th class="py-2 pr-3">Status</th><th class="py-2"></th>
                </tr>
              </thead>
              <tbody>
                @for (f of facilities(); track f.id) {
                  <tr class="border-b border-line" [class.bg-brand-soft]="f.id === selectedId()">
                    <td class="py-2 pr-3 font-semibold">{{ f.name }}</td>
                    <td class="py-2 pr-3 tabular-nums">{{ f.code }}</td>
                    <td class="py-2 pr-3">{{ label(f.type) }}</td>
                    <td class="py-2 pr-3">{{ f.parentId ? directory.nameOf(f.parentId) : '' }}</td>
                    <td class="py-2 pr-3">{{ label(f.status) }}</td>
                    <td class="py-2 flex gap-2 justify-end">
                      <button type="button" (click)="select(f)"
                              class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold">
                        Departments and rooms
                      </button>
                      @if (canManage(f)) {
                        <button type="button" (click)="toggleFacility(f)" [disabled]="busy()"
                                class="min-h-[34px] px-3 rounded-field border border-line text-xs font-semibold text-slate">
                          {{ f.status === 'ACTIVE' ? 'Deactivate' : 'Activate' }}
                        </button>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }

        @if (parentOptions().length > 0 || organizationWide) {
          <form [formGroup]="facilityForm" (ngSubmit)="createFacility()"
                class="grid grid-cols-1 md:grid-cols-5 gap-3 items-end border-t border-line pt-4">
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Code</span>
              <input formControlName="code" class="min-h-[40px] px-3 border border-line rounded-field uppercase" />
            </label>
            <label class="flex flex-col gap-1.5 md:col-span-2">
              <span class="text-xs font-semibold text-slate">Name</span>
              <input formControlName="name" class="min-h-[40px] px-3 border border-line rounded-field" />
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Type</span>
              <select formControlName="type" class="min-h-[40px] px-2 border border-line rounded-field">
                @for (t of facilityTypes(); track t) { <option [value]="t">{{ label(t) }}</option> }
              </select>
            </label>
            <label class="flex flex-col gap-1.5">
              <span class="text-xs font-semibold text-slate">Under hospital</span>
              <select formControlName="parentId" class="min-h-[40px] px-2 border border-line rounded-field"
                      [attr.disabled]="facilityForm.value.type === 'HOSPITAL' ? true : null">
                @if (organizationWide) { <option value="">None</option> }
                @for (h of parentOptions(); track h.id) { <option [value]="h.id">{{ h.name }}</option> }
              </select>
            </label>
            <div class="md:col-span-5 flex justify-end">
              <button type="submit" [disabled]="busy()"
                      class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
                Register facility
              </button>
            </div>
          </form>
        }
      </section>

      <!-- Departments and locations of the selected facility -->
      @if (selected(); as facility) {
        <section class="bg-white border border-line rounded-card p-6 flex flex-col gap-4">
          <h2 class="text-base font-bold">{{ facility.name }}: departments and rooms</h2>

          @if (departments().length === 0) {
            <p class="text-sm text-slate">No departments yet.</p>
          }
          @for (d of departments(); track d.id) {
            <div class="border border-line rounded-field p-4 flex flex-col gap-2">
              <div class="flex items-center gap-3">
                <span class="font-semibold">{{ d.name }}</span>
                <span class="text-xs text-mute tabular-nums">{{ d.code }} · {{ label(d.type) }} · {{ label(d.status) }}</span>
                <div class="flex-1"></div>
                @if (canManage(facility)) {
                  <button type="button" (click)="toggleDepartment(d)" [disabled]="busy()"
                          class="min-h-[32px] px-3 rounded-field border border-line text-xs font-semibold text-slate">
                    {{ d.status === 'ACTIVE' ? 'Deactivate' : 'Activate' }}
                  </button>
                }
              </div>
              <ul class="flex flex-wrap gap-2">
                @for (l of locationsOf(d.id); track l.id) {
                  <li class="text-xs px-2.5 py-1 rounded-full border border-line flex items-center gap-2"
                      [class.opacity-60]="l.status === 'INACTIVE'">
                    {{ l.name }} ({{ l.code }}, {{ label(l.type) }}{{ l.capacity !== null ? ', ' + l.capacity : '' }})
                    @if (canManage(facility)) {
                      <button type="button" (click)="toggleLocation(l)" class="underline text-slate">
                        {{ l.status === 'ACTIVE' ? 'deactivate' : 'activate' }}
                      </button>
                    }
                  </li>
                }
              </ul>
            </div>
          }

          @if (canManage(facility) && facility.status === 'ACTIVE') {
            <form [formGroup]="departmentForm" (ngSubmit)="createDepartment(facility)"
                  class="grid grid-cols-1 md:grid-cols-4 gap-3 items-end border-t border-line pt-4">
              <span class="md:col-span-4 text-sm font-semibold">Add a department</span>
              <input formControlName="code" placeholder="Code" aria-label="Department code"
                     class="min-h-[40px] px-3 border border-line rounded-field uppercase" />
              <input formControlName="name" placeholder="Name" aria-label="Department name"
                     class="min-h-[40px] px-3 border border-line rounded-field" />
              <select formControlName="type" aria-label="Department type" class="min-h-[40px] px-2 border border-line rounded-field">
                @for (t of departmentTypes; track t) { <option [value]="t">{{ label(t) }}</option> }
              </select>
              <button type="submit" [disabled]="busy()"
                      class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
                Add department
              </button>
            </form>

            @if (activeDepartments().length > 0) {
              <form [formGroup]="locationForm" (ngSubmit)="createLocation()"
                    class="grid grid-cols-1 md:grid-cols-6 gap-3 items-end">
                <span class="md:col-span-6 text-sm font-semibold">Add a room, counter or ward</span>
                <select formControlName="departmentId" aria-label="Department"
                        class="min-h-[40px] px-2 border border-line rounded-field">
                  @for (d of activeDepartments(); track d.id) { <option [value]="d.id">{{ d.name }}</option> }
                </select>
                <input formControlName="code" placeholder="Code" aria-label="Room code"
                       class="min-h-[40px] px-3 border border-line rounded-field uppercase" />
                <input formControlName="name" placeholder="Name" aria-label="Room name"
                       class="min-h-[40px] px-3 border border-line rounded-field" />
                <select formControlName="type" aria-label="Room type" class="min-h-[40px] px-2 border border-line rounded-field">
                  @for (t of locationTypes; track t) { <option [value]="t">{{ label(t) }}</option> }
                </select>
                <input formControlName="capacity" type="number" min="0" placeholder="Capacity" aria-label="Capacity"
                       class="min-h-[40px] px-3 border border-line rounded-field" />
                <button type="submit" [disabled]="busy()"
                        class="min-h-[40px] px-4 rounded-control bg-brand text-white text-sm font-bold disabled:opacity-60">
                  Add room
                </button>
              </form>
            }
          }
        </section>
      }
    </div>
  `
})
export class OrganizationAdminComponent implements OnInit {
  private readonly api = inject(OrganizationService);
  private readonly auth = inject(AuthService);
  readonly directory = inject(FacilityDirectory);
  private readonly fb = inject(FormBuilder).nonNullable;

  readonly label = label;
  readonly departmentTypes = DEPARTMENT_TYPES;
  readonly locationTypes = LOCATION_TYPES;
  readonly organizationWide = ORGANIZATION_WIDE.some((r) => this.auth.hasRole(r));

  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly profileMissing = signal(false);
  readonly profileSaved = signal(false);
  readonly facilities = this.directory.facilities;
  readonly selectedId = signal<string | null>(null);
  readonly departments = signal<Department[]>([]);
  readonly locations = signal<Location[]>([]);

  readonly selected = computed(() => this.facilities().find((f) => f.id === this.selectedId()) ?? null);
  readonly activeDepartments = computed(() => this.departments().filter((d) => d.status === 'ACTIVE'));
  /** Hospitals this user may register a facility under. */
  readonly parentOptions = computed(() =>
    this.facilities().filter((f) => f.type === 'HOSPITAL' && f.status === 'ACTIVE' && this.canManage(f))
  );
  readonly facilityTypes = computed(() =>
    this.organizationWide ? FACILITY_TYPES : FACILITY_TYPES.filter((t) => t !== 'HOSPITAL')
  );

  readonly profileForm = this.fb.group({
    legalName: ['', Validators.required],
    displayName: ['', Validators.required],
    countryCode: ['ET', Validators.required],
    defaultCurrency: ['ETB', Validators.required],
    timeZone: ['Africa/Addis_Ababa', Validators.required],
    taxIdentifier: [''],
    phone: [''],
    email: ['']
  });

  readonly facilityForm = this.fb.group({
    code: ['', Validators.required],
    name: ['', Validators.required],
    type: ['BRANCH', Validators.required],
    parentId: ['']
  });

  readonly departmentForm = this.fb.group({
    code: ['', Validators.required],
    name: ['', Validators.required],
    type: ['CLINICAL', Validators.required]
  });

  readonly locationForm = this.fb.group({
    departmentId: ['', Validators.required],
    code: ['', Validators.required],
    name: ['', Validators.required],
    type: ['CONSULTATION_ROOM', Validators.required],
    capacity: ['']
  });

  ngOnInit(): void {
    this.directory.refresh();
    this.api.profile().subscribe({
      next: (p) => this.profileForm.patchValue({ ...p, taxIdentifier: p.taxIdentifier ?? '', phone: p.phone ?? '', email: p.email ?? '' }),
      error: (e: HttpErrorResponse) => {
        if (e.error?.error?.code === 'PROFILE_NOT_SET_UP') this.profileMissing.set(true);
        else this.fail(e);
      }
    });
  }

  canManage(f: Facility): boolean {
    if (this.organizationWide) return true;
    const allowed = this.auth.currentUser()?.allowedFacilities ?? [];
    return allowed.includes(f.id) || (f.parentId !== null && allowed.includes(f.parentId));
  }

  saveProfile(): void {
    if (this.profileForm.invalid) {
      this.error.set('Fill in the legal name, display name, country, currency and time zone.');
      return;
    }
    const v = this.profileForm.getRawValue();
    this.run(this.api.saveProfile({
      ...v,
      countryCode: v.countryCode.toUpperCase(),
      defaultCurrency: v.defaultCurrency.toUpperCase()
    }), () => {
      this.profileMissing.set(false);
      this.profileSaved.set(true);
    });
  }

  createFacility(): void {
    const v = this.facilityForm.getRawValue();
    if (!v.code || !v.name) {
      this.error.set('A facility needs a code and a name.');
      return;
    }
    const parentId = v.type === 'HOSPITAL' ? null : v.parentId || null;
    this.run(this.api.createFacility({
      code: v.code.toUpperCase(), name: v.name, type: v.type as Facility['type'], parentId
    }), () => {
      this.facilityForm.reset({ code: '', name: '', type: 'BRANCH', parentId: '' });
      this.directory.refresh();
    });
  }

  toggleFacility(f: Facility): void {
    this.run(this.api.setFacilityActive(f.id, f.status !== 'ACTIVE'), () => this.directory.refresh());
  }

  select(f: Facility): void {
    this.selectedId.set(f.id);
    this.loadStructure(f.id);
  }

  locationsOf(departmentId: string): Location[] {
    return this.locations().filter((l) => l.departmentId === departmentId);
  }

  createDepartment(f: Facility): void {
    const v = this.departmentForm.getRawValue();
    if (!v.code || !v.name) {
      this.error.set('A department needs a code and a name.');
      return;
    }
    this.run(this.api.createDepartment(f.id, { code: v.code.toUpperCase(), name: v.name, type: v.type as Department['type'] }), () => {
      this.departmentForm.reset({ code: '', name: '', type: 'CLINICAL' });
      this.loadStructure(f.id);
    });
  }

  toggleDepartment(d: Department): void {
    this.run(this.api.setDepartmentActive(d.id, d.status !== 'ACTIVE'), () => this.loadStructure(d.facilityId));
  }

  createLocation(): void {
    const v = this.locationForm.getRawValue();
    const departmentId = v.departmentId || this.activeDepartments()[0]?.id;
    if (!departmentId || !v.code || !v.name) {
      this.error.set('A room needs a department, a code and a name.');
      return;
    }
    const capacity = v.capacity === '' ? null : Number(v.capacity);
    this.run(this.api.createLocation(departmentId, {
      code: v.code.toUpperCase(), name: v.name, type: v.type as Location['type'], capacity
    }), () => {
      this.locationForm.reset({ departmentId, code: '', name: '', type: 'CONSULTATION_ROOM', capacity: '' });
      const facility = this.selectedId();
      if (facility) this.loadStructure(facility);
    });
  }

  toggleLocation(l: Location): void {
    this.run(this.api.setLocationActive(l.id, l.status !== 'ACTIVE'), () => this.loadStructure(l.facilityId));
  }

  private loadStructure(facilityId: string): void {
    this.api.departments(facilityId).subscribe({
      next: (d) => {
        this.departments.set(d);
        if (!this.locationForm.value.departmentId && d.length > 0) {
          this.locationForm.patchValue({ departmentId: d.find((x) => x.status === 'ACTIVE')?.id ?? '' });
        }
      },
      error: (e) => this.fail(e)
    });
    this.api.locations(facilityId).subscribe({ next: (l) => this.locations.set(l), error: (e) => this.fail(e) });
  }

  private run<T>(call: import('rxjs').Observable<T>, done: (value: T) => void): void {
    this.busy.set(true);
    this.error.set(null);
    this.profileSaved.set(false);
    call.subscribe({
      next: (value) => {
        this.busy.set(false);
        done(value);
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.fail(e);
      }
    });
  }

  private fail(e: HttpErrorResponse): void {
    const details = e.error?.error?.details as Array<{ field: string; message: string }> | undefined;
    const first = details && details.length > 0 ? ` (${details[0].field}: ${details[0].message})` : '';
    this.error.set((e.error?.error?.message ?? 'The change could not be saved.') + first);
  }
}
