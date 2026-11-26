import MarkdownIt from 'markdown-it';

const md = new MarkdownIt({ html: true, linkify: true, breaks: true });

export const marked: any = Object.assign(
  (src: string) => md.render(String(src || '')),
  {
    parse: (src: string) => md.render(String(src || '')),
    setOptions: () => {},
  }
);

export default marked;
