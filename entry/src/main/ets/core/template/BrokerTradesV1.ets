/**
 * 内置模板：券商历史成交列表（broker_trades_v1）。
 *
 * 这是 ArkTS 侧的模板来源；同一内容以 JSON 资产形式随各端分发
 * （assets/broker_trades_v1.json，Kotlin 侧从 classpath 读取），
 * scripts/export_template_json.mjs 由本常量生成该 JSON，一致性审计保证二者相等。
 *
 * 字段语义（与规格 §4.1 六列输出对应）：
 *   datetime 成交日期 | name 证券名称 | code 证券编码 | price 价格 | qty 数量 | amount 成交额
 *   direction 买卖方向（可选输出列）| status 状态标签（剥离）| netAmount 发生金额（成交额的回退来源）
 *
 * 券商预设（同花顺 / 东方财富 / 通达信）的列名集合仅作匹配候选，
 * 均未经真实券商文件或截图逐一验证。
 */
import type { ListTemplate } from './TemplateTypes';

export class BrokerTradesV1 {
  static readonly ID: string = 'broker_trades_v1';

  static template(): ListTemplate {
    const t: ListTemplate = {
      id: 'broker_trades_v1',
      version: 1,
      name: '券商历史成交',
      description: '券商 App「历史成交 / 当日成交」列表或卡片截图 → 六列 Excel（成交日期 / 证券名称 / 证券编码 / 价格 / 数量 / 成交额）',
      kind: 'list',
      minSignals: 3,
      columns: [
        { field: 'datetime', aliases: ['成交日期', '成交时间', '成交日期时间', '成交年月日', '成交时刻'], priority: 5, kind: 'datetime', required: false },
        { field: 'datetime', aliases: ['委托日期', '委托时间', '发生日期', '发生时间', '交易日期'], priority: 3, kind: 'datetime', required: false },
        { field: 'datetime', aliases: ['日期', '时间'], priority: 1, kind: 'datetime', required: false },
        { field: 'code', aliases: ['证券代码', '证券编码', '股票代码', '股票编码', '证券号'], priority: 5, kind: 'code', required: false },
        { field: 'code', aliases: ['代码'], priority: 3, kind: 'code', required: false },
        { field: 'name', aliases: ['证券名称', '股票名称', '证券简称', '股票简称'], priority: 5, kind: 'text', required: false },
        { field: 'name', aliases: ['名称'], priority: 2, kind: 'text', required: false },
        { field: 'price', aliases: ['成交价格', '成交价', '成交均价'], priority: 5, kind: 'number', required: false },
        { field: 'price', aliases: ['委托价格', '委托价', '挂单价格'], priority: 2, kind: 'number', required: false },
        { field: 'price', aliases: ['价格'], priority: 1, kind: 'number', required: false },
        { field: 'qty', aliases: ['成交数量', '成交股数'], priority: 5, kind: 'number', required: false },
        { field: 'qty', aliases: ['委托数量', '委托股数', '挂单量'], priority: 2, kind: 'number', required: false },
        { field: 'qty', aliases: ['数量', '股数'], priority: 1, kind: 'number', required: false },
        { field: 'amount', aliases: ['成交金额', '成交额', '成交数额'], priority: 5, kind: 'number', required: false },
        { field: 'amount', aliases: ['金额'], priority: 1, kind: 'number', required: false },
        { field: 'netAmount', aliases: ['发生金额', '发生额'], priority: 3, kind: 'number', required: false },
        { field: 'direction', aliases: ['买卖标志', '买卖方向', '方向', '操作', '买卖', '交易类型', '业务名称', '摘要'], priority: 5, kind: 'text', required: false },
        { field: 'status', aliases: ['状态', '订单状态', '委托状态', '成交状态'], priority: 5, kind: 'text', required: false },
        { field: 'ignore', aliases: ['手续费', '印花税', '过户费', '佣金', '规费', '备注', '合同编号', '委托编号', '股东代码', '市场', '币种', '营业部', '发生数量'], priority: 5, kind: 'text', required: false }
      ],
      direction: {
        buy: ['买入', '证券买入', '申购', '红股入账', '转入', '股息入账', '红利入账', '买'],
        sell: ['卖出', '证券卖出', '赎回', '转出', '卖']
      },
      colorRoles: [
        { role: 'red', direction: 'BUY' },
        { role: 'blue', direction: 'SELL' },
        { role: 'green', direction: 'SELL' }
      ],
      statusWords: ['全部成交', '部分成交', '已成', '部成', '已报', '待报', '已撤', '撤单', '废单', '成交'],
      dropRowPatterns: ['^合计', '^总计', '^小计', '^本页', '^共\\s*\\d+\\s*[笔条]', '^当日', '^查询', '汇总', '^--+', '^[-—]+$'],
      output: {
        header: ['成交日期', '证券名称', '证券编码', '价格', '数量', '成交额'],
        fields: ['datetime', 'name', 'code', 'price', 'qty', 'amount'],
        directionColumn: false
      },
      code: { defaultLength: 6, minLength: 3, maxLength: 6 },
      reconcile: { absTolerance: 0.01, relTolerance: 0.0005, netRelTolerance: 0.005 },
      dedup: { fields: ['datetime', 'code', 'price', 'qty', 'amount'] },
      presets: [
        { name: '同花顺', headers: ['成交日期', '证券代码', '证券名称', '买卖标志', '成交数量', '成交价格', '成交金额', '成交时间', '状态'], note: '预设未经真实券商文件或截图验证' },
        { name: '东方财富', headers: ['成交时间', '证券代码', '证券名称', '买卖方向', '成交价格', '成交数量', '成交金额', '发生金额', '手续费'], note: '预设未经真实券商文件或截图验证' },
        { name: '通达信', headers: ['成交日期', '证券代码', '证券名称', '买卖', '成交价格', '成交数量', '成交金额', '交易类别'], note: '预设未经真实券商文件或截图验证' }
      ]
    };
    return t;
  }
}
