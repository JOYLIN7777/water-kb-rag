import { describe, it, expect } from 'vitest'
import {
  normalizeMarkdown,
  normalizeTables,
  isRealQuestion,
  markSuggestions,
  normalizeTs,
  shouldKeepCached,
  queuedForSession,
  finishedAtFrom,
  stripFollowUpBlock,
  parseFollowUps,
  escapeBareUrls
} from './chatText'
import { mapWithConcurrency } from './concurrent'

describe('normalizeMarkdown', () => {
  it('并列加粗小标题统一顶格，去掉不一致的列表符号', () => {
    const out = normalizeMarkdown('**预报**：加快建设\n- **预警**：强化分析\n**预演**：依托模型\n- **预案**：优化调度')
    expect(out).toBe('**预报**：加快建设\n**预警**：强化分析\n**预演**：依托模型\n**预案**：优化调度')
  })

  it('给标题后不空格的 Markdown 补空格', () => {
    expect(normalizeMarkdown('###一、总体要求')).toBe('### 一、总体要求')
    expect(normalizeMarkdown('####1.小节')).toBe('#### 1.小节')
  })

  it('保留行首缩进', () => {
    expect(normalizeMarkdown('  ##标题')).toBe('  ## 标题')
  })

  it('不动正文里出现在句中的 #', () => {
    expect(normalizeMarkdown('水库水位 #1 号测点')).toBe('水库水位 #1 号测点')
  })

  it('已有空格的标题不再重复加', () => {
    expect(normalizeMarkdown('## 已有空格')).toBe('## 已有空格')
  })
})

describe('normalizeTables', () => {
  it('把空格对齐的多行文本转成 Markdown 表格', () => {
    const input = '序号  特征水位  相应水位\n1      123.5     120.0\n2      125.0     121.0'
    const out = normalizeTables(input)
    expect(out).toContain('| 序号 | 特征水位 | 相应水位 |')
    expect(out).toContain('| --- | --- | --- |')
    expect(out).toContain('| 1 | 123.5 | 120.0 |')
  })

  it('列数不一致的行不转成表格，原样保留', () => {
    const input = '甲乙  丙丁\n单列'
    expect(normalizeTables(input)).toBe(input)
  })

  it('普通正文段落不受影响', () => {
    const text = '这是一段正常的回答文本。\n换行也保留。'
    expect(normalizeTables(text)).toBe(text)
  })
})

describe('isRealQuestion', () => {
  it('以问号结尾的短问句算推荐问题', () => {
    expect(isRealQuestion('云溪水库的汛限水位是多少？')).toBe(true)
    expect(isRealQuestion('闸门开启有哪些操作原则?')).toBe(true)
  })

  it('网址、引用片段不算', () => {
    expect(isRealQuestion('详见 https://example.com 的说明？')).toBe(false)
    expect(isRealQuestion('参考【片段1】的内容？')).toBe(false)
  })

  it('逗号太多的说明文字不算', () => {
    expect(isRealQuestion('关于水位，流量，闸门，以及调度，如何安排？')).toBe(false)
  })

  it('太短、太长、不带问号的都不算', () => {
    expect(isRealQuestion('在吗？')).toBe(false)
    expect(isRealQuestion('这是一句没有问号的陈述')).toBe(false)
  })
})

describe('markSuggestions', () => {
  it('给列表里的真实问句加 ask-suggest 类', () => {
    const html = '<ul><li>汛限水位是多少？</li><li>这是一段说明文字</li></ul>'
    const out = markSuggestions(html)
    expect(out).toContain('class="ask-suggest" data-q="汛限水位是多少？"')
    expect(out).not.toContain('class="ask-suggest">这是一段说明文字')
  })

  it('段落里的普通问句不标记（「是否现在开始？」等确认句不再被误判）', () => {
    const html = '<p>请随时提出需求，是否现在开始？</p>'
    const out = markSuggestions(html)
    expect(out).toBe(html)
    expect(out).not.toContain('ask-suggest')
  })

  it('圆点列举的问句行仍可点击（不丢列表型推荐问题）', () => {
    const html = '<p>• 如何编写符合规范的响应类？<br>• pom.xml 依赖是否兼容？</p>'
    const out = markSuggestions(html)
    expect(out).toContain('class="ask-suggest" data-q="如何编写符合规范的响应类？"')
    expect(out).toContain('data-q="pom.xml 依赖是否兼容？"')
  })

  it('对没有问句的 HTML 原样返回', () => {
    const html = '<p>普通回答内容</p>'
    expect(markSuggestions(html)).toBe(html)
  })
})

describe('normalizeTs', () => {
  it('数字时间戳原样返回', () => {
    expect(normalizeTs(1700000000000)).toBe(1700000000000)
  })

  it('ISO 纳秒字符串截到毫秒后转成时间戳', () => {
    const nano = '2026-11-26T10:56:55.233589571'
    const t = normalizeTs(nano)
    // ISO 无时区后缀按本地时间解析，用本地时间构造期望值
    expect(t).toBe(new Date(2026, 10, 26, 10, 56, 55, 233).getTime())
  })

  it('空值和非法值返回 undefined', () => {
    expect(normalizeTs(null)).toBeUndefined()
    expect(normalizeTs(undefined)).toBeUndefined()
    expect(normalizeTs(NaN)).toBeUndefined()
    expect(normalizeTs('not a date')).toBeUndefined()
  })
})

describe('shouldKeepCached', () => {
  it('内存比服务端多消息时保留内存态（流式未落库，切走再切回不能丢）', () => {
    expect(shouldKeepCached(4, 2)).toBe(true)
  })

  it('条数持平（回答已完成落库）允许服务端覆盖', () => {
    expect(shouldKeepCached(4, 4)).toBe(false)
  })

  it('服务端更新（其他设备发消息）用服务端覆盖', () => {
    expect(shouldKeepCached(2, 4)).toBe(false)
  })
})

describe('queuedForSession', () => {
  const list = [
    { sid: 'A', text: '问题A1' },
    { sid: 'B', text: '问题B1' },
    { sid: 'A', text: '问题A2' }
  ]

  it('只返回当前会话的排队项，且保留全局下标', () => {
    const got = queuedForSession(list, 'A')
    expect(got.map(x => x.item.text)).toEqual(['问题A1', '问题A2'])
    expect(got.map(x => x.i)).toEqual([0, 2])
  })

  it('新会话没有排队项时返回空（不会串台显示别的会话的排队）', () => {
    expect(queuedForSession(list, 'C')).toEqual([])
  })
})

describe('finishedAtFrom', () => {
  it('完成时刻 = 开始时间 + 耗时', () => {
    expect(finishedAtFrom(1000, 2500)).toBe(3500)
  })

  it('没有耗时则用开始时间兜底', () => {
    expect(finishedAtFrom(1000, undefined)).toBe(1000)
    expect(finishedAtFrom(1000, 0)).toBe(1000)
  })

  it('开始时间非法返回 undefined，耗时非法按无耗时兜底', () => {
    expect(finishedAtFrom(undefined, 100)).toBeUndefined()
    expect(finishedAtFrom(NaN, 100)).toBeUndefined()
    expect(finishedAtFrom(1000, -5)).toBe(1000)
  })
})

describe('推荐追问标记块', () => {
  const text = '正文回答内容。\n【推荐追问】\n汛限水位是多少？\n闸门如何开启？\n【推荐追问结束】'

  it('解析出标记块里的推荐问题', () => {
    expect(parseFollowUps(text)).toEqual(['汛限水位是多少？', '闸门如何开启？'])
  })

  it('剥离标记块后正文干净，不含标记文字', () => {
    const body = stripFollowUpBlock(text)
    expect(body).toBe('正文回答内容。')
    expect(body).not.toContain('推荐追问')
  })

  it('没有标记块时不误判正文问句', () => {
    expect(parseFollowUps('是否现在开始？')).toEqual([])
    expect(stripFollowUpBlock('是否现在开始？')).toBe('是否现在开始？')
  })
})

const tick = (ms: number) => new Promise(r => setTimeout(r, ms))

describe('mapWithConcurrency', () => {
  it('结果按输入顺序返回', async () => {
    const got = await mapWithConcurrency([10, 5, 1], 3, async n => {
      await tick(n)
      return n * 2
    })
    expect(got.map(r => r.value)).toEqual([20, 10, 2])
    expect(got.every(r => r.ok)).toBe(true)
  })

  it('并发不超过 limit', async () => {
    let inFlight = 0, peak = 0
    await mapWithConcurrency([1, 2, 3, 4, 5, 6], 2, async () => {
      inFlight++
      peak = Math.max(peak, inFlight)
      await tick(10)
      inFlight--
      return true
    })
    expect(peak).toBeLessThanOrEqual(2)
    expect(peak).toBe(2)
  })

  it('并发确实比串行快', async () => {
    const started = Date.now()
    await mapWithConcurrency([1, 2, 3, 4], 4, async () => { await tick(30); return true })
    const elapsed = Date.now() - started
    expect(elapsed).toBeLessThan(100) // 串行会是 120ms
  })

  it('单项失败不影响其它任务', async () => {
    const got = await mapWithConcurrency([1, 2, 3], 2, async n => {
      if (n === 2) throw new Error('fail')
      return n
    })
    expect(got[0].ok).toBe(true)
    expect(got[1].ok).toBe(false)
    expect(got[2].ok).toBe(true)
    expect((got[1].error as Error).message).toBe('fail')
  })

  it('onStart 收到每个任务的序号', async () => {
    const started: number[] = []
    await mapWithConcurrency(['a', 'b', 'c'], 2, async () => true,
      (i, total) => { started.push(i); expect(total).toBe(3) })
    expect(started.sort()).toEqual([0, 1, 2])
  })
})

describe('escapeBareUrls', () => {
  it('完整URL带端口和#时只链接网址本身，后面中文不吞进链接', () => {
    const out = escapeBareUrls(
      '登录地址（https://qsz.digitwater.com:8090/qsz/matrix/#login）属于平台接入系统，因此遵循相同双因子认证规则。'
    )
    expect(out).toContain('<https://qsz.digitwater.com:8090/qsz/matrix/#login>')
    expect(out).toContain('）属于平台接入系统')  // 中文和全角括号留在链接外
    expect(out).not.toMatch(/<[^>]*属于/)        // 链接目标里不能含中文
  })

  it('裸域名转自动链接，不让marked吞并后面中文', () => {
    const out = escapeBareUrls('官网（www.mwr.gov.cn）、广西（slt.gxzf.gov.cn）或其他公告')
    expect(out).toContain('<http://www.mwr.gov.cn>')
    expect(out).toContain('<http://slt.gxzf.gov.cn>')
  })

  it('重复处理不会把链接再包一层', () => {
    const once = escapeBareUrls('调用地址：POST https://10.78.134.129/sf/login（政务外网）')
    const twice = escapeBareUrls(once)
    expect(twice).toBe(once)
    expect(twice).not.toContain('[[')
  })

  it('不误伤版本号、日期、数值', () => {
    expect(escapeBareUrls('版本 v1.2.3，2026.11.30，水位 123.45 米')).toBe('版本 v1.2.3，2026.11.30，水位 123.45 米')
  })
})

describe('markSuggestions 成组裸问句', () => {
  it('<br>分隔的多条裸问句都标记为可点击', () => {
    const html = '<p>水利部文件要求的期限是多久？<br>广西水利厅是否发布过整改通告？<br>全国系统能否公布名单？</p>'
    const out = markSuggestions(html)
    expect((out.match(/ask-suggest/g) || []).length).toBe(3)
  })

  it('孤立的确认问句仍不标记', () => {
    const out = markSuggestions('<p>请随时提出需求，是否现在开始？</p>')
    expect(out).not.toContain('ask-suggest')
  })
})

describe('stripFollowUpBlock 流式前缀', () => {
  it('隐藏未凑齐的追问标记前缀', () => {
    expect(stripFollowUpBlock('正文内容【推荐追')).toBe('正文内容')
    expect(stripFollowUpBlock('正文内容【推荐追问】问题？')).toBe('正文内容')
  })
  it('不误伤正常正文的方括号标记', () => {
    expect(stripFollowUpBlock('依据【片段3】的数据')).toBe('依据【片段3】的数据')
  })
})
