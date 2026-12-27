import { Routes } from '@angular/router';
import { anonymousOnly, permissionGuard, roleGuard, signedIn } from './core/auth/role.guard';
import { landingRedirect } from './core/auth/landing.guard';

/**
 * Everyone lands on the dashboard, which shows their own work and starts with a
 * button to the screen their role works on (core/auth/landing.ts).
 */
export const routes: Routes = [
  { path: '', pathMatch: 'full', canActivate: [landingRedirect], children: [] },

  {
    path: 'home',
    canActivate: [roleGuard()],
    loadComponent: () => import('./features/home/home.component').then((m) => m.HomeComponent)
  },
  {
    path: 'messages',
    canActivate: [roleGuard()],
    loadComponent: () => import('./features/collaboration/messages.component').then((m) => m.MessagesComponent)
  },
  {
    path: 'tasks',
    canActivate: [roleGuard()],
    loadComponent: () => import('./features/collaboration/tasks.component').then((m) => m.TasksComponent)
  },
  {
    path: 'reception',
    canActivate: [roleGuard('RECEPTIONIST', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'ORG_ADMIN', 'SUPER_ADMIN')],
    loadComponent: () =>
      import('./features/reception/registration.component').then((m) => m.RegistrationComponent)
  },
  {
    path: 'patients',
    canActivate: [permissionGuard('patient.read')],
    loadComponent: () => import('./features/patients/patients.component').then((m) => m.PatientsComponent)
  },
  {
    path: 'patients/:id',
    canActivate: [permissionGuard('patient.read')],
    loadComponent: () =>
      import('./features/patients/patient-record.component').then((m) => m.PatientRecordComponent)
  },
  {
    path: 'queue',
    canActivate: [permissionGuard('queue.manage', 'queue.call', 'triage.record')],
    loadComponent: () =>
      import('./features/reception/queue-board.component').then((m) => m.QueueBoardComponent)
  },
  {
    path: 'appointments',
    canActivate: [permissionGuard('appointment.manage', 'queue.manage')],
    loadComponent: () =>
      import('./features/appointments/appointments.component').then((m) => m.AppointmentsComponent)
  },
  {
    path: 'clinic-sessions',
    canActivate: [permissionGuard('schedule.manage')],
    loadComponent: () => import('./features/appointments/schedules.component').then((m) => m.SchedulesComponent)
  },
  {
    path: 'triage',
    canActivate: [permissionGuard('triage.record')],
    loadComponent: () => import('./features/triage/triage.component').then((m) => m.TriageComponent)
  },
  {
    path: 'consultations',
    canActivate: [permissionGuard('encounter.sign')],
    loadComponent: () => import('./features/clinical/consultations.component').then((m) => m.ConsultationsComponent)
  },
  {
    path: 'consultation',
    canActivate: [permissionGuard('encounter.document')],
    loadComponent: () => import('./features/clinical/consultation.component').then((m) => m.ConsultationComponent)
  },
  {
    path: 'consultation/:encounterId',
    canActivate: [permissionGuard('encounter.document')],
    loadComponent: () => import('./features/clinical/consultation.component').then((m) => m.ConsultationComponent)
  },
  {
    path: 'treatment-plans',
    canActivate: [permissionGuard('encounter.sign')],
    loadComponent: () => import('./features/plans/plans.component').then((m) => m.PlansComponent)
  },
  {
    path: 'treatment-plans/new',
    canActivate: [permissionGuard('encounter.sign')],
    loadComponent: () => import('./features/plans/plan-form.component').then((m) => m.PlanFormComponent)
  },
  {
    path: 'treatment-plans/:id',
    canActivate: [permissionGuard('encounter.document')],
    loadComponent: () => import('./features/plans/plan.component').then((m) => m.PlanComponent)
  },
  {
    path: 'laboratory',
    canActivate: [permissionGuard('lab.collect', 'lab.process', 'lab.verify')],
    loadComponent: () =>
      import('./features/laboratory/worklist.component').then((m) => m.WorklistComponent)
  },
  {
    path: 'laboratory/examinations',
    canActivate: [permissionGuard('order.place', 'encounter.document', 'lab.process', 'lab.verify', 'lab.catalogue.manage')],
    loadComponent: () => import('./features/laboratory/examinations.component').then((m) => m.ExaminationsComponent)
  },
  {
    path: 'laboratory/tests',
    canActivate: [permissionGuard('lab.catalogue.manage')],
    loadComponent: () => import('./features/laboratory/lab-tests.component').then((m) => m.LabTestsComponent)
  },
  {
    path: 'laboratory/analysers',
    canActivate: [permissionGuard('lab.process', 'lab.verify', 'lab.catalogue.manage')],
    loadComponent: () => import('./features/laboratory/analysers.component').then((m) => m.AnalysersComponent)
  },
  {
    path: 'radiology',
    canActivate: [permissionGuard('imaging.perform', 'imaging.report')],
    loadComponent: () => import('./features/radiology/radiology-worklist.component').then((m) => m.RadiologyWorklistComponent)
  },
  {
    path: 'radiology/procedures',
    canActivate: [permissionGuard('imaging.catalogue.manage')],
    loadComponent: () => import('./features/radiology/procedures.component').then((m) => m.ProceduresComponent)
  },
  {
    path: 'pharmacy',
    canActivate: [permissionGuard('pharmacy.dispense')],
    loadComponent: () => import('./features/pharmacy/dispensing.component').then((m) => m.DispensingComponent)
  },
  {
    path: 'pharmacy/stock',
    canActivate: [permissionGuard('stock.manage', 'pharmacy.dispense')],
    loadComponent: () => import('./features/pharmacy/stock.component').then((m) => m.StockComponent)
  },
  {
    path: 'pharmacy/medicines',
    canActivate: [permissionGuard('formulary.manage')],
    loadComponent: () => import('./features/pharmacy/medicines.component').then((m) => m.MedicinesComponent)
  },
  {
    path: 'billing',
    canActivate: [permissionGuard('billing.collect', 'billing.invoice')],
    loadComponent: () => import('./features/billing/cashier.component').then((m) => m.CashierComponent)
  },
  {
    path: 'wards',
    canActivate: [permissionGuard('admission.manage', 'admission.request', 'ward.manage', 'billing.collect', 'billing.approve')],
    loadComponent: () => import('./features/admission/bed-board.component').then((m) => m.BedBoardComponent)
  },
  {
    path: 'admissions/:id',
    canActivate: [permissionGuard('admission.manage', 'admission.request', 'encounter.document', 'ward.manage', 'billing.collect', 'billing.approve')],
    loadComponent: () => import('./features/admission/admission.component').then((m) => m.AdmissionComponent)
  },
  {
    path: 'nursing',
    canActivate: [permissionGuard('observation.record', 'medication.administer')],
    loadComponent: () => import('./features/nursing/nursing-station.component').then((m) => m.NursingStationComponent)
  },
  {
    path: 'nursing/patients/:patientId',
    canActivate: [permissionGuard('observation.record', 'medication.administer', 'encounter.document')],
    loadComponent: () => import('./features/nursing/ward-chart.component').then((m) => m.WardChartComponent)
  },
  {
    path: 'organisation',
    canActivate: [permissionGuard('facility.manage')],
    loadComponent: () =>
      import('./features/organization/organization-admin.component').then((m) => m.OrganizationAdminComponent)
  },
  {
    path: 'staff',
    canActivate: [permissionGuard('user.read')],
    loadComponent: () => import('./features/organization/staff.component').then((m) => m.StaffComponent)
  },
  {
    path: 'catalogue',
    canActivate: [permissionGuard('tariff.manage', 'billing.approve')],
    loadComponent: () => import('./features/organization/catalogue.component').then((m) => m.CatalogueComponent)
  },
  {
    path: 'sign-in',
    canActivate: [anonymousOnly],
    loadComponent: () => import('./features/auth/sign-in.component').then((m) => m.SignInComponent)
  },
  {
    path: 'access-reviews',
    canActivate: [permissionGuard('access.review')],
    loadComponent: () => import('./features/access/access-reviews.component').then((m) => m.AccessReviewsComponent)
  },
  {
    path: 'account/authenticator',
    canActivate: [signedIn],
    loadComponent: () => import('./features/auth/authenticator.component').then((m) => m.AuthenticatorComponent)
  },
  { path: 'not-permitted', loadComponent: () => import('./features/auth/not-permitted.component').then((m) => m.NotPermittedComponent) },
  { path: '**', redirectTo: '' }
];
