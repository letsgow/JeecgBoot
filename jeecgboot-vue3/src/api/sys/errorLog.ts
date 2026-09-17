import { defHttp } from '/@/utils/http/axios';

/**
 * Trigger an Ajax error for the built-in error log page.
 */
export const fireErrorApi = () => defHttp.get({ url: '/error' });
