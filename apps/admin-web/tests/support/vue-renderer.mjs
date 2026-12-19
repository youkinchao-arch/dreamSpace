import { createRenderer,nextTick } from 'vue';

export function element(tag,text='') {
  const node=Object.assign(new EventTarget(),{tag,text,props:{},style:{},children:[],parent:null});
  Object.defineProperty(node,'options',{get:()=>nodes(node,child=>child.tag==='option')});
  return node;
}
export const renderer=createRenderer({
  createElement:tag=>element(tag), createText:text=>element('#text',text),createComment:text=>element('#comment',text),
  setText:(node,text)=>{node.text=text;},setElementText:(node,text)=>{node.text=text;node.children=[];},
  patchProp:(node,key,old,value)=>{node.props[key]=value;if(key==='value'){node.value=value;node._value=value;}},
  parentNode:node=>node.parent,nextSibling:node=>node.parent?.children[node.parent.children.indexOf(node)+1],
  insert(node,parent,anchor){
    if(node.parent)node.parent.children.splice(node.parent.children.indexOf(node),1);
    node.parent=parent;
    const index=anchor?parent.children.indexOf(anchor):-1;
    if(index<0)parent.children.push(node);else parent.children.splice(index,0,node);
  },
  remove(node){if(node.parent)node.parent.children.splice(node.parent.children.indexOf(node),1);node.parent=null;}
});
export function nodes(root,predicate) { return [...(predicate(root)?[root]:[]),...root.children.flatMap(child=>nodes(child,predicate))]; }
export function content(root) { return [root.text,...root.children.map(content)].filter(Boolean).join(' '); }
export async function flush() { await nextTick();await new Promise(setImmediate);await nextTick(); }
