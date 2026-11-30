/* Acha código morto na interface: funções e constantes que ninguém usa,
   e métodos da ponte nativa (SessaoNative) que a interface não chama mais. Sai com erro se achar. */
const fs=require('fs'),path=require('path'),acorn=require('acorn'),walk=require('acorn-walk');
const root=path.join(__dirname,'..');
const html=fs.readFileSync(path.join(root,'index.html'),'utf8');
const js=html.slice(html.indexOf('<script>')+8,html.lastIndexOf('</script>'));
const ast=acorn.parse(js,{ecmaVersion:'latest',sourceType:'script'});
const decl=new Map(),uses=new Map();
const add=(m,n,node)=>{if(!m.has(n))m.set(n,[]);m.get(n).push(node)};
walk.full(ast,(node,st,type)=>{
  if(node.type==='FunctionDeclaration'&&node.id)add(decl,node.id.name,node);
  if(node.type==='VariableDeclarator'&&node.id.type==='Identifier'&&node.init&&/Function|ArrowFunction|Object|Class/.test(node.init.type))add(decl,node.id.name,node);
});
walk.ancestor(ast,{Identifier(node,anc){
  const p=anc[anc.length-2];
  if(p&&(p.type==='FunctionDeclaration'||p.type==='VariableDeclarator')&&p.id===node)return;
  if(p&&p.type==='MemberExpression'&&p.property===node&&!p.computed)return;
  if(p&&p.type==='Property'&&p.key===node&&!p.computed&&!p.shorthand)return;
  add(uses,node.name,node);
}});
const dead=[...decl.keys()].filter(n=>!uses.has(n)&&!/^__/.test(n));
/* funções penduradas em objetos (ex.: Player.algo=...) que ninguém lê */
const setP=new Map(),readP=new Set(),fnDecl=new Set([...decl].filter(([k,v])=>v.some(x=>x.type==='FunctionDeclaration')).map(([k])=>k));
walk.ancestor(ast,{MemberExpression(node,anc){
  if(node.computed||node.property.type!=='Identifier')return;const n=node.property.name,p=anc[anc.length-2];
  if(p&&p.type==='AssignmentExpression'&&p.left===node){if(/Function/.test(p.right.type)||(p.right.type==='Identifier'&&fnDecl.has(p.right.name)))setP.set(n,node);return}
  readP.add(n);
}});
const html2=html.slice(0,html.indexOf('<script>'));
for(const [n] of setP)if(!readP.has(n)&&!/^(__|on)/.test(n)&&!html2.includes(n))dead.push(n+' (propriedade)');
/* métodos da ponte declarados no app Android que a interface não usa */
let bridgeDead=[];
const ma=path.join(root,'android/src/com/krio/sessao/MainActivity.java');
if(fs.existsSync(ma)){
  const src=fs.readFileSync(ma,'utf8');
  const meth=[...src.matchAll(/@JavascriptInterface\s+public\s+\S+\s+(\w+)\s*\(/g)].map(m=>m[1]);
  bridgeDead=meth.filter(m=>!new RegExp('\\.'+m+'\\b').test(js));
}
/* janelas window.__x que o app nativo chama: precisam existir na interface */
if(dead.length||bridgeDead.length){
  if(dead.length)console.error('Código sem uso na interface:',dead.join(', '));
  if(bridgeDead.length)console.error('Métodos da ponte nativa sem uso:',bridgeDead.join(', '));
  process.exit(1);
}
console.log('Sem código morto.');
