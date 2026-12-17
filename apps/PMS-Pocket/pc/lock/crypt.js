/* Pure-JS SHA-256 (works on http pages, where crypto.subtle is missing) + password lock:
   key = SHA-256 chain (salt, password) ×ITER; keystream = SHA-256(key ‖ counter); check = SHA-256(key ‖ "chk")[0..16]. */
function ppH(m){var K=[],I=[],p=2,n=0;while(n<64){for(var q=2;q*q<=p;q++)if(p%q===0)break;if(q*q>p){if(n<8)I[n]=(Math.pow(p,1/2)%1)*4294967296|0;K[n++]=(Math.pow(p,1/3)%1)*4294967296|0;}p++;}
var l=m.length,N=((l+9+63)>>6)<<6,b=new Uint8Array(N);b.set(m);b[l]=128;var bl=l*8;b[N-1]=bl&255;b[N-2]=bl>>>8&255;b[N-3]=bl>>>16&255;b[N-4]=bl/16777216&255;b[N-5]=bl/4294967296&255;
var h=I.slice(),w=[],o,i,a,c,d,e,f,g,k,z,t,u;
for(o=0;o<N;o+=64){for(i=0;i<16;i++)w[i]=b[o+4*i]<<24|b[o+4*i+1]<<16|b[o+4*i+2]<<8|b[o+4*i+3];
for(i=16;i<64;i++){t=w[i-15];u=w[i-2];w[i]=((t>>>7|t<<25)^(t>>>18|t<<14)^t>>>3)+((u>>>17|u<<15)^(u>>>19|u<<13)^u>>>10)+w[i-7]+w[i-16]|0;}
a=h[0];c=h[1];d=h[2];e=h[3];f=h[4];g=h[5];k=h[6];z=h[7];
for(i=0;i<64;i++){t=z+((f>>>6|f<<26)^(f>>>11|f<<21)^(f>>>25|f<<7))+(f&g^~f&k)+K[i]+w[i]|0;u=((a>>>2|a<<30)^(a>>>13|a<<19)^(a>>>22|a<<10))+(a&c^a&d^c&d)|0;z=k;k=g;g=f;f=e+t|0;e=d;d=c;c=a;a=t+u|0;}
h[0]=h[0]+a|0;h[1]=h[1]+c|0;h[2]=h[2]+d|0;h[3]=h[3]+e|0;h[4]=h[4]+f|0;h[5]=h[5]+g|0;h[6]=h[6]+k|0;h[7]=h[7]+z|0;}
var r=new Uint8Array(32);for(i=0;i<8;i++){r[4*i]=h[i]>>>24;r[4*i+1]=h[i]>>>16&255;r[4*i+2]=h[i]>>>8&255;r[4*i+3]=h[i]&255;}return r;}
function ppCat(a,b){var r=new Uint8Array(a.length+b.length);r.set(a);r.set(b,a.length);return r;}
function ppKey(pw,salt,it){var k=ppH(ppCat(salt,new TextEncoder().encode(pw)));for(var i=0;i<it;i++)k=ppH(ppCat(k,salt));return k;}
function ppChk(k){return ppH(ppCat(k,new TextEncoder().encode('chk'))).slice(0,16);}
function ppXor(k,data){var out=new Uint8Array(data.length),cb=new Uint8Array(4),ks;for(var i=0;i<data.length;i++){if(i%32===0){var n=i/32;cb[0]=n>>>24;cb[1]=n>>>16&255;cb[2]=n>>>8&255;cb[3]=n&255;ks=ppH(ppCat(k,cb));}out[i]=data[i]^ks[i%32];}return out;}
function ppB64(u){var s='';for(var i=0;i<u.length;i+=32768)s+=String.fromCharCode.apply(null,u.subarray(i,i+32768));return btoa(s);}
function ppUnB64(s){var b=atob(s),u=new Uint8Array(b.length);for(var i=0;i<b.length;i++)u[i]=b.charCodeAt(i);return u;}
