import { Injectable, computed, inject, signal } from '@angular/core';
import { Facility } from './organization.models';
import { OrganizationService } from './organization.service';

/**
 * Facility names for the whole workstation. Loaded once per session; the
 * organisation screen calls refresh() after it changes something.
 */
@Injectable({ providedIn: 'root' })
export class FacilityDirectory {
  private readonly organization = inject(OrganizationService);
  private readonly list = signal<Facility[]>([]);

  readonly facilities = this.list.asReadonly();
  readonly byId = computed(() => new Map(this.list().map((f) => [f.id, f])));

  refresh(): void {
    this.organization.facilities().subscribe({
      next: (facilities) => this.list.set(facilities),
      // Names are a convenience: without them the header shows the short identifier.
      error: () => this.list.set([])
    });
  }

  clear(): void {
    this.list.set([]);
  }

  nameOf(id: string | null | undefined): string | null {
    if (!id) return null;
    return this.byId().get(id)?.name ?? null;
  }
}
