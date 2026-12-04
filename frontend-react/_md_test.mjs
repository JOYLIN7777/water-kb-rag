import { marked, Renderer } from 'marked';

const text = '前言：\n\n```json\n{"resCode": "HP001"}\n```\n\n说明';

const r = new Renderer();
r.code = ({ text: code, lang }) => {
  // 模拟 renderCodeBlock：内含 <div> <span> <i> 三种标签
  return `<div class="code-block"><div class="code-head"><span>${lang}</span></div>`
    + `<pre><code><span class="code-line">{ <i class="j-key">"resCode"</i>: <i class="j-str">"HP001"</i> }</span></code></pre></div>`;
};

const out = marked.parse(text, { breaks: true, renderer: r });
console.log('RAW_OUTPUT:');
console.log(out);
console.log('---');
console.log('HAS_ESCAPED_I:', out.includes('&lt;i'));
console.log('HAS_REAL_I:', out.includes('<i class="j-key"'));
