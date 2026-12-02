export function Brand({ inverse = false }: { inverse?: boolean }) {
  return <a className={`brand ${inverse ? 'brand-inverse' : ''}`} href="#top" aria-label="DACS — на главную"><span className="brand-mark" aria-hidden="true"><i /></span><span>DACS<span className="brand-period">.</span></span></a>
}
