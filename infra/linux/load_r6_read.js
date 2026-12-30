import http from 'k6/http';
import { sleep } from 'k6';
import { Rate, Trend, Counter } from 'k6/metrics';

// Run only through the R6 TEST guard. This client performs anonymous GETs only.
const base = 'http://127.0.0.1:5180/api/';
const names = ['search', 'detail', 'categories'];
const urls = [
  'mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=10&keyword=Java',
  'mall4cloud_product/ua/spu/prod_info?spuId=9910000000011',
  'mall4cloud_product/ua/category/shop_category_list?shopId=0',
];
const vus = Number(__ENV.USERS);
const seconds = Number(__ENV.SECONDS_TEST);
if (__ENV.MORROW_R6_TEST_GUARD !== 'verified' || ![50, 100, 200].includes(vus)
    || ![35, 1200].includes(seconds) || (seconds === 1200 && vus !== 100)) {
  throw new Error('Use the verified R6 TEST runner and bounded load');
}
const errors = new Rate('business_errors');
const bad = new Counter('bad_replies');
const limited = new Counter('limited');
const server = new Counter('server_errors');
const times = names.map((name) => new Trend('endpoint_' + name, true));
export const options = {
  vus, duration: seconds + 's', gracefulStop: '6s', maxRedirects: 0,
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
  // Abort guards protect the TEST host. Acceptance additionally requires zero bad replies.
  thresholds: {
    business_errors: [{ threshold: 'rate<0.05', abortOnFail: true, delayAbortEval: '8s' }],
    http_req_duration: [{ threshold: 'p(95)<3000', abortOnFail: true, delayAbortEval: '10s' }],
  },
};
export default function () {
  const sample = (__VU + __ITER) % 10;
  const index = sample < 5 ? 0 : sample < 8 ? 1 : 2;
  const response = http.get(base + urls[index], {
    headers: { locale: 'zh_CN' }, timeout: '4s', tags: { name: names[index] },
  });
  let ok = false;
  let rateLimited = response.status === 429;
  try {
    const body = response.json();
    const data = body.data;
    rateLimited = rateLimited || body.code === 'RATE_LIMITED';
    ok = response.status === 200 && body.code === '00000' && !!data
      && (index === 0 ? data.total > 0 && Array.isArray(data.list)
        && data.list.some((group) => group.spus.some((spu) => String(spu.spuId) === '9910000000011'))
        : index === 1 ? String(data.spuId) === '9910000000011'
          && data.saleStatus === 'ON_SALE' && data.skus.length > 0
          : Array.isArray(data) && data.length > 0);
  } catch (_) { ok = false; }
  times[index].add(response.timings.duration);
  errors.add(!ok);
  bad.add(ok ? 0 : 1);
  limited.add(rateLimited ? 1 : 0);
  server.add(response.status >= 500 ? 1 : 0);
  sleep(0.22 + Math.random() * 0.16);
}
