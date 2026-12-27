import { ChangeDetectionStrategy, Component } from '@angular/core';

/** The welcome card's picture: a clinician beside a chart. Drawn here, so nothing is fetched. */
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'selam-hero-art',
  template: `
    <svg viewBox="0 0 320 240" class="w-full h-full" aria-hidden="true">
      <path d="M38 240C18 176 40 92 118 58s178 4 192 92c6 38-6 70-18 90z" fill="#D9EAFE"/>
      <g>
        <rect x="26" y="86" width="104" height="78" rx="12" fill="#fff" opacity=".95"/>
        <circle cx="46" cy="106" r="9" fill="#EDF6FF"/>
        <path d="M46 111.500c-3.400-2.300-5-4.200-5-6.500 0-1.700 1.300-2.900 2.700-2.900.9 0 1.700.4 2.300 1.200.6-.8 1.400-1.200 2.300-1.200 1.400 0 2.700 1.200 2.700 2.900 0 2.300-1.600 4.200-5 6.500z" fill="#E65B62"/>
        <rect x="62" y="100" width="46" height="5" rx="2.500" fill="#B9D6F8"/><rect x="62" y="109" width="30" height="4" rx="2" fill="#DCE8F5"/>
        <path d="M38 142h15l6-13 9 24 7-15 5 4h38" fill="none" stroke="#1677E8" stroke-width="2.600" stroke-linecap="round" stroke-linejoin="round"/>
      </g>
      <g>
        <rect x="42" y="180" width="72" height="42" rx="10" fill="#fff" opacity=".95"/>
        <rect x="53" y="205" width="8" height="8" rx="2" fill="#9FC6F6"/><rect x="66" y="198" width="8" height="15" rx="2" fill="#5DA2F0"/>
        <rect x="79" y="191" width="8" height="22" rx="2" fill="#1677E8"/><rect x="92" y="201" width="8" height="12" rx="2" fill="#16A6A0"/>
      </g>
      <g fill="none" stroke="#8FBDF3" stroke-width="2.500" stroke-linecap="round">
        <path d="M284 236c4-24 2-44-2-60"/>
      </g>
      <g fill="#A9CDF7">
        <path d="M283 196c12-4 20-14 20-27-13 2-21 13-20 27z"/><path d="M285 216c13-1 22-10 25-22-13-1-24 8-25 22z"/><path d="M281 206c-9-4-15-12-15-23 10 2 16 11 15 23z"/>
      </g>
      <!-- coat -->
      <path d="M128 240c2-42 14-58 44-66l32-4 32 5c28 8 38 26 40 65z" fill="#fff"/>
      <path d="M128 240c2-42 14-58 44-66l6-1c-14 16-18 40-18 67z" fill="#E6EFFA"/>
      <path d="M276 240c-2-39-12-57-40-65l-6-1c14 16 20 40 20 66z" fill="#E6EFFA"/>
      <path d="M181 170l23 34 23-34-5-12h-36z" fill="#16A6A0"/>
      <path d="M190 146h28v20c0 8-6 14-14 14s-14-6-14-14z" fill="#8A5636"/>
      <path d="M190 158c8 8 20 8 28 0v-6h-28z" fill="#744528"/>
      <path d="M181 168l-9 8 8 26 24 34-14-46z" fill="#F4F8FD" stroke="#D5E2F1" stroke-width="1.500"/>
      <path d="M227 168l9 8-8 26-24 34 14-46z" fill="#F4F8FD" stroke="#D5E2F1" stroke-width="1.500"/>
      <path d="M204 236v4" stroke="#D5E2F1" stroke-width="2"/>
      <!-- stethoscope -->
      <path d="M180 172c-6 26 2 42 14 44M228 172c4 20 4 30 2 38" fill="none" stroke="#17324F" stroke-width="3.600" stroke-linecap="round"/>
      <circle cx="229" cy="215" r="6.500" fill="#17324F"/><circle cx="229" cy="215" r="3" fill="#9FB6CE"/>
      <!-- head -->
      <path d="M170 104c-6 0-8 5-7 11s5 10 9 9zM238 104c6 0 8 5 7 11s-5 10-9 9z" fill="#8A5636"/>
      <path d="M170 96c0-22 14-34 34-34s34 12 34 34v18c0 24-16 40-34 40s-34-16-34-40z" fill="#9C6540"/>
      <path d="M167 104c-6-34 10-56 38-56s43 20 36 56c-4-4-5-12-7-20-12 2-34 2-46-6-6 6-12 14-14 26z" fill="#1E2A3A"/>
      <path d="M181 100c4-3 9-3 13-1M214 99c4-2 9-2 13 1" fill="none" stroke="#1E2A3A" stroke-width="2.600" stroke-linecap="round"/>
      <circle cx="188" cy="110" r="2.700" fill="#1E2A3A"/><circle cx="220" cy="110" r="2.700" fill="#1E2A3A"/>
      <g fill="none" stroke="#17324F" stroke-width="2"><rect x="178" y="102" width="20" height="16" rx="7"/><rect x="210" y="102" width="20" height="16" rx="7"/><path d="M198 109c4-2 8-2 12 0"/></g>
      <path d="M204 112c-2 6-4 10 0 11" fill="none" stroke="#744528" stroke-width="2" stroke-linecap="round"/>
      <path d="M193 132c6 6 16 6 22 0-6 2-16 2-22 0z" fill="#fff" stroke="#744528" stroke-width="1.500" stroke-linejoin="round"/>
      <!-- pocket and tablet -->
      <rect x="236" y="206" width="22" height="5" rx="2" fill="#1677E8"/>
      <path d="M148 240l8-30c1-4 4-6 8-6h38c4 0 6 3 5 7l-7 29z" fill="#1677E8"/><path d="M155 240l6-26c.600-2 2-3 4-3h31c2 0 3.500 1.500 3 4l-6 25z" fill="#EDF6FF"/>
      <path d="M170 222h20M168 230h16" stroke="#8FBDF3" stroke-width="3" stroke-linecap="round"/>
      <path d="M196 226c6-4 13-3 15 1s-2 7-8 9l-10 4h-4z" fill="#9C6540"/>
      <g fill="#fff"><path d="M132 48l3 7 7 3-7 3-3 7-3-7-7-3 7-3z"/><path d="M278 78l2 5 5 2-5 2-2 5-2-5-5-2 5-2z"/></g>
    </svg>
  `
})
export class HeroArtComponent {}
