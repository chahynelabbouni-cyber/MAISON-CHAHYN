# ART has no LambdaMetafactory and this toolchain has no desugaring: remove the 4 lambdas in ORT's Java API.
import re, sys, os
d = sys.argv[1]
for f in ['providers/OrtCUDAProviderOptions.java', 'providers/OrtTensorRTProviderOptions.java']:
    p = os.path.join(d, f); s = open(p).read()
    s = s.replace('super(loadLibraryAndCreate(PROVIDER, () -> create(getApiHandle())));', 'super(unsupported());')
    s = s.rstrip()[:-1] + '\n  private static long unsupported() throws OrtException { throw new OrtException("Not available on Android"); }\n}\n'
    open(p, 'w').write(s)
p = os.path.join(d, 'providers/StringConfigProviderOptions.java'); s = open(p).read()
s = s.replace('''    return options.entrySet().stream()
        .map(e -> e.getKey() + "=" + e.getValue())
        .collect(Collectors.joining(";", "", ";"));''', '''    StringBuilder sb = new StringBuilder();
    for (java.util.Map.Entry<String, String> e : options.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append(';');
    return sb.toString();''')
open(p, 'w').write(s)
p = os.path.join(d, 'TensorInfo.java'); s = open(p).read()
s = re.sub(r'Arrays\.stream\(dimensionNames\)\s*\.map\(\s*a -> \{.*?\}\)\s*\.collect\(Collectors\.joining\(","\)\)', 'String.join(",", dimensionNames)', s, flags=re.S)
open(p, 'w').write(s)
