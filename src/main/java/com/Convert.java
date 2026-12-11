package com;

import com.args.ConvertArgs;
import com.bean.MHapInfo;
import com.bean.Region;
import com.bean.RegionType;
import com.bean.StrandType;
import com.common.Util;
import htsjdk.samtools.*;
import htsjdk.samtools.util.BlockCompressedOutputStream;
import htsjdk.tribble.readers.TabixReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

public class Convert {
    public static final Logger log = LoggerFactory.getLogger(Convert.class);

    ConvertArgs args = new ConvertArgs();
    Util util = new Util();
    public RegionType regionType; // 区域类型
    public File inputFile; // sam/bam文件

    // Order of mHap records: chromosome, start, end, methylation string, strand. Each key is
    // compared in turn. The previous comparator added weighted compareTo results, and a
    // String.compareTo result (a length or character difference) could outweigh the start and
    // end positions, so a record with a long methylation string could be written after records
    // that start later.
    private static final Comparator<Map.Entry<String, MHapInfo>> MHAP_ENTRY_ORDER = new Comparator<Map.Entry<String, MHapInfo>>() {
        public int compare(Map.Entry<String, MHapInfo> e1, Map.Entry<String, MHapInfo> e2) {
            MHapInfo o1 = e1.getValue();
            MHapInfo o2 = e2.getValue();
            int c = o1.getChrom().compareTo(o2.getChrom());
            if (c == 0) {
                c = o1.getStart().compareTo(o2.getStart());
            }
            if (c == 0) {
                c = o1.getEnd().compareTo(o2.getEnd());
            }
            if (c == 0) {
                c = o1.getCpg().compareTo(o2.getCpg());
            }
            if (c == 0) {
                c = o1.getStrand().compareTo(o2.getStrand());
            }
            return c;
        }
    };

    // Returns false if the conversion failed
    public boolean convert(ConvertArgs convertArgs) throws Exception {
        log.info("command.Convert start!");
        args = convertArgs;

        // 校验命令正确性
        boolean checkResult = checkArgs();
        if (!checkResult) {
            log.error("Checkargs fail, please check the command.");
            return false;
        }

        // 数据初始化
        boolean initResult = initData();
        if (!initResult) {
            log.error("InitData fail, please check the command.");
            return false;
        }

        String mhapFileName = "";
        if (args.getOutputFile() == null || args.getOutputFile().equals("")) {
            mhapFileName = "out.mhap";
        } else {
            mhapFileName = args.getOutputFile().substring(0, args.getOutputFile().length() - 3);
        }
        BufferedWriter bufferedWriter = util.createOutputFile("", mhapFileName);

        if (args.isPat()) {
            boolean convertPatResult = convertPat(bufferedWriter);
            if (!convertPatResult) {
                log.error("convertPat fail, please check the command.");
                bufferedWriter.close();
                new File(mhapFileName).delete();
                return false;
            }
        } else {
            boolean convertBamResult = convertBam(bufferedWriter);
            if (!convertBamResult) {
                log.error("convertBam fail, please check the command.");
                bufferedWriter.close();
                new File(mhapFileName).delete();
                return false;
            }
        }

        bufferedWriter.close();

        // convert mhap file to .gz file
        log.info("Start generate .gz file...");
        String gzFileName = mhapFileName + ".gz";
        InputStream inputStream = new FileInputStream(mhapFileName);
        OutputStream outputStream = new BlockCompressedOutputStream(new File(gzFileName));
        byte[] b = new byte[1024];
        int len = inputStream.read(b);
        while (len > 0) {
            outputStream.write(b, 0, len);
            len = inputStream.read(b);
        }
        inputStream.close();
        outputStream.close();
        new File(mhapFileName).delete();

        log.info("command.Convert end! ");
        return true;
    }

    private boolean convertBam(BufferedWriter bufferedWriter) throws Exception {
        if (regionType == RegionType.SINGLE_REGION) { // 单区间
            // 解析region
            Region region = util.parseRegion(args.getRegion());
            boolean getSingleRegionDataResult = getSingleRegionData(region, bufferedWriter);
            if (!getSingleRegionDataResult) {
                log.error("getSingleRegionData fail, please check the command.");
                return false;
            }
        } else if (regionType == RegionType.WHOLE_FILE) { // 整个文件
            boolean getWholeFileDataResult = getWholeFileData(bufferedWriter);
            if (!getWholeFileDataResult) {
                log.error("getWholeFileData fail, please check the command.");
                return false;
            }
        } else if (regionType == RegionType.MULTI_REGION) { // bed文件的基因
            boolean getWholeFileDataResult = getMultiRegionData(bufferedWriter);
            if (!getWholeFileDataResult) {
                log.error("getWholeFileData fail, please check the command.");
                return false;
            }
        }

        return true;
    }

    private boolean convertPat(BufferedWriter bufferedWriter) throws Exception {
        // Chromosomes of the pat file, in file order. A wgbstools pat file is sorted by CpG
        // index, so every chromosome must form one block of lines.
        List<String> patChromList = new ArrayList<>();
        BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream(args.getInputFile()))));
        String patLine = "";
        String lastChrom = "";
        while ((patLine = bufferedReader.readLine()) != null && !patLine.equals("")) {
            String chrom = patLine.split("\t")[0];
            if (!chrom.equals(lastChrom)) {
                if (patChromList.contains(chrom)) {
                    log.error("The pat file is not sorted: chromosome " + chrom + " appears in more than one block of lines.");
                    bufferedReader.close();
                    return false;
                }
                patChromList.add(chrom);
                lastChrom = chrom;
            }
        }
        bufferedReader.close();
        log.info("Get chrom order end.");

        // CpG positions of every chromosome in the CpG file
        Map<String, List<Integer>> cpgPosListMap = new HashMap<>();
        TabixReader tabixReader = new TabixReader(args.getCpgPath());
        String cpgLine;
        while ((cpgLine = tabixReader.readLine()) != null) {
            String[] fields = cpgLine.split("\t");
            if (cpgLine.isEmpty() || cpgLine.startsWith("#") || fields.length < 3) {
                continue; // skip header, comment and malformed lines
            }
            List<Integer> chromCpgPosList = cpgPosListMap.get(fields[0]);
            if (chromCpgPosList == null) {
                chromCpgPosList = new ArrayList<>();
                cpgPosListMap.put(fields[0], chromCpgPosList);
            }
            chromCpgPosList.add(Integer.valueOf(fields[1]));
        }
        tabixReader.close();
        log.info("Read cpg reference file end.");

        // wgbstools numbers the CpGs of its reference genome one chromosome after another. If the
        // pat file covers every chromosome of the CpG file, the pat file gives that order. Otherwise
        // the default order of wgbstools init_genome is used: only chromosomes named (chr)N, X, Y,
        // M or MT, sorted 1, 2, ..., X, Y, M. Using only the chromosomes present in the pat file
        // would shift the positions of every chromosome after a missing one.
        for (String chrom : patChromList) {
            if (!cpgPosListMap.containsKey(chrom)) {
                log.error("Chromosome " + chrom + " of the pat file is not in the CpG file " + args.getCpgPath());
                return false;
            }
        }
        List<String> genomeChromList = new ArrayList<>();
        for (String chrom : cpgPosListMap.keySet()) {
            if (isWgbstoolsChrom(chrom)) {
                genomeChromList.add(chrom);
            }
        }
        List<String> chromOrder;
        if (patChromList.containsAll(genomeChromList)) {
            chromOrder = patChromList;
        } else {
            Collections.sort(genomeChromList, new Comparator<String>() {
                public int compare(String c1, String c2) {
                    int c = Integer.compare(wgbstoolsChromRank(c1), wgbstoolsChromRank(c2));
                    return c != 0 ? c : c1.compareTo(c2);
                }
            });
            chromOrder = genomeChromList;
            int lastRank = -1;
            for (String chrom : patChromList) {
                int rank = chromOrder.indexOf(chrom);
                if (rank < lastRank || rank < 0) {
                    log.error("The pat file does not cover every chromosome of the CpG file, and its chromosome order "
                            + patChromList + " differs from the default wgbstools order " + chromOrder
                            + ". The CpG indexes cannot be mapped to positions.");
                    return false;
                }
                lastRank = rank;
            }
        }
        Map<String, Integer> chromOffsetMap = new HashMap<>();
        int offset = 0;
        for (String chrom : chromOrder) {
            chromOffsetMap.put(chrom, offset);
            offset += cpgPosListMap.get(chrom).size();
        }

        long completeLine = 0L;
        bufferedReader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream(args.getInputFile()))));
        lastChrom = "";
        List<Integer> chromCpgPosList = null;
        int chromOffset = 0;
        Map<String, MHapInfo> mHapInfoMap = new HashMap<>();
        while ((patLine = bufferedReader.readLine()) != null && !patLine.equals("")) {
            completeLine++;
            if (completeLine % 1000000 == 0) { // 每一百万条打印进度
                log.info("Complete convert pat file "  + completeLine + " lines.");
            }

            String[] fields = patLine.split("\t");
            if (fields.length < 4) {
                continue;
            }
            String thisChrom = fields[0];
            int startLine = Integer.parseInt(fields[1]);
            String cpgInfoStr = fields[2];
            int readNum = Integer.parseInt(fields[3]);

            if (!thisChrom.equals(lastChrom)) {
                if (!lastChrom.equals("")) {
                    writeSortedMHap(mHapInfoMap, bufferedWriter);
                    log.info("Convert " + lastChrom + " end.");
                    mHapInfoMap = new HashMap<>();
                }
                chromCpgPosList = cpgPosListMap.get(thisChrom);
                chromOffset = chromOffsetMap.get(thisChrom);
                lastChrom = thisChrom;
            }

            // Every CpG index of the line must fall on the line's own chromosome
            int first = startLine - chromOffset - 1;
            int last = first + cpgInfoStr.length() - 1;
            if (first < 0 || last >= chromCpgPosList.size()) {
                log.error("Line " + completeLine + " of the pat file: CpG indexes " + startLine + "-"
                        + (startLine + cpgInfoStr.length() - 1) + " are outside chromosome " + thisChrom
                        + " (indexes " + (chromOffset + 1) + "-" + (chromOffset + chromCpgPosList.size())
                        + "). The CpG file does not match the reference genome of the pat file.");
                bufferedReader.close();
                return false;
            }
            String cpgStr = patToMethString(cpgInfoStr);
            if (cpgStr == null) {
                log.error("Line " + completeLine + " of the pat file: unexpected character in " + cpgInfoStr
                        + " (expected C, T or .).");
                bufferedReader.close();
                return false;
            }

            if (args.isFilterFlag()) { // skip reads with missing CpGs
                if (!cpgStr.contains(".")) {
                    addMHapInfo(mHapInfoMap, new MHapInfo(thisChrom, chromCpgPosList.get(first),
                            chromCpgPosList.get(last), cpgStr, readNum, "+"));
                }
            } else if (args.isCutFlag()) { // one record per run of called CpGs
                int i = 0;
                while (i < cpgStr.length()) {
                    if (cpgStr.charAt(i) == '.') {
                        i++;
                        continue;
                    }
                    int j = i;
                    while (j < cpgStr.length() && cpgStr.charAt(j) != '.') {
                        j++;
                    }
                    addMHapInfo(mHapInfoMap, new MHapInfo(thisChrom, chromCpgPosList.get(first + i),
                            chromCpgPosList.get(first + j - 1), cpgStr.substring(i, j), readNum, "+"));
                    i = j;
                }
            } else { // 20250702 pat convert support include missing site
                addMHapInfo(mHapInfoMap, new MHapInfo(thisChrom, chromCpgPosList.get(first),
                        chromCpgPosList.get(last), cpgStr, readNum, "+"));
            }
        }
        bufferedReader.close();

        writeSortedMHap(mHapInfoMap, bufferedWriter);
        log.info("Convert " + lastChrom + " end.");

        return true;
    }

    // Chromosomes kept by wgbstools init_genome: (chr)N, X, Y, M or MT
    private static boolean isWgbstoolsChrom(String chrom) {
        return chrom.matches("^(chr)?(\\d+|[XYM]|MT)$");
    }

    // Rank of a chromosome in the default wgbstools order (chromosome_order in init_genome.py)
    private static int wgbstoolsChromRank(String chrom) {
        String c = chrom.startsWith("chr") ? chrom.substring(3) : chrom;
        if (c.matches("\\d{1,9}")) {
            return Integer.parseInt(c);
        } else if (c.equals("X")) {
            return 1000000000;
        } else if (c.equals("Y")) {
            return 1000000001;
        } else if (c.equals("M") || c.equals("MT")) {
            return 1000000002;
        }
        return 1000000003;
    }

    // Methylation string of a pat pattern: C -> 1, T -> 0, . -> . (null for any other character)
    private static String patToMethString(String pattern) {
        StringBuilder sb = new StringBuilder(pattern.length());
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == 'C') {
                sb.append('1');
            } else if (c == 'T') {
                sb.append('0');
            } else if (c == '.') {
                sb.append('.');
            } else {
                return null;
            }
        }
        return sb.toString();
    }

    private static void addMHapInfo(Map<String, MHapInfo> mHapInfoMap, MHapInfo mHapInfo) {
        String key = mHapInfo.indexByReadAndStrand();
        MHapInfo old = mHapInfoMap.get(key);
        if (old != null) {
            old.setCnt(old.getCnt() + mHapInfo.getCnt());
        } else {
            mHapInfoMap.put(key, mHapInfo);
        }
    }

    private static void writeSortedMHap(Map<String, MHapInfo> mHapInfoMap, BufferedWriter bufferedWriter) throws IOException {
        List<Map.Entry<String, MHapInfo>> mHapInfoMapSorted = new ArrayList<Map.Entry<String, MHapInfo>>(mHapInfoMap.entrySet());
        Collections.sort(mHapInfoMapSorted, MHAP_ENTRY_ORDER);
        for (Map.Entry<String, MHapInfo> mHapInfo : mHapInfoMapSorted) {
            bufferedWriter.write(mHapInfo.getValue().print() + "\n");
        }
    }

    private boolean checkArgs() {
        if (args.getInputFile().isEmpty() || args.getCpgPath().isEmpty()) {
            log.error("Please specify -i and -c options.");
            return false;
        }
        if (args.isPat()) {
            if (!args.getInputFile().endsWith(".pat.gz")) {
                log.error("-pat opt should be input .pat.gz file.");
                return false;
            }
        } else {
            if (!args.getInputFile().endsWith(".bam") && !args.getInputFile().endsWith(".sam")) {
                log.error("should be input bam/sam file.");
                return false;
            }
        }
        if (!args.getMode().equals("BS") && !args.getMode().equals("TAPS")) {
            log.error("-m opt should be specified as BS or TAPS. Current: " + args.getMode());
            return false;
        }
        if (!args.getCpgPath().isEmpty() && !args.getCpgPath().endsWith(".gz")) {
            log.error("-c opt should be followed by a .gz file.");
            return false;
        }
        if (!args.getOutputFile().isEmpty() && !args.getOutputFile().endsWith(".mhap.gz") && !args.getOutputFile().endsWith(".mhapsuite.gz")) {
            log.error("-o opt should be followed by a .mhap.gz file.");
            return false;
        }
        if (!args.getBedPath().isEmpty() && !args.getBedPath().endsWith(".bed")) {
            log.error("-b opt should be followed by a .bed file.");
            return false;
        }

        return true;
    }

    private boolean initData() {
        if (args.getRegion() != null && !args.getRegion().isEmpty()) {
            regionType = RegionType.SINGLE_REGION;
        } else if (args.getBedPath() != null && !args.getBedPath().isEmpty()) {
            regionType = RegionType.MULTI_REGION;
        } else if (args.getInputFile() != null && !args.getInputFile().isEmpty()
                && args.getCpgPath() != null && !args.getCpgPath().isEmpty()) {
            regionType = RegionType.WHOLE_FILE;
        } else {
            return false;
        }

        // 打开sam/bam文件
        inputFile = new File(args.getInputFile());
        if (inputFile == null || !inputFile.exists()) {
            log.error("The input file do not exist.");
            return false;
        }

        return true;
    }

    private boolean getWholeFileData(BufferedWriter bufferedWriter) throws Exception {
        SamReader samReader = SamReaderFactory.makeDefault().open(inputFile);
        SAMFileHeader samFileHeader = samReader.getFileHeader(); // sam文件头
        List<SAMSequenceRecord> samFileHeaderList = samFileHeader.getSequenceDictionary().getSequences();

        for (int i = 0; i < samFileHeaderList.size(); i++) {
            SAMSequenceRecord samSequenceRecord = samFileHeaderList.get(i); // sam每个染色体的信息
            Region region = new Region();
            region.setChrom(samSequenceRecord.getSequenceName());
            region.setStart(samSequenceRecord.getStart());
            region.setEnd(samSequenceRecord.getEnd());

            log.info("Convert " + region.getChrom() + " start!");
            boolean getSingleRegionDataResult = getSingleRegionData(region, bufferedWriter);
            if (!getSingleRegionDataResult) {
                log.error("getSingleRegionData fail, please check the command.");
                return false;
            }
            log.info("Convert " + region.toHeadString() + " completed!");
        }

        return true;
    }

    private boolean getMultiRegionData(BufferedWriter bufferedWriter) throws Exception {
        List<Region> regionList = util.getBedRegionList(args.getBedPath());
        for (Region region : regionList) {
            boolean getSingleRegionDataResult = getSingleRegionData(region, bufferedWriter);
            if (!getSingleRegionDataResult) {
                log.info("getSingleRegionData fail, please check the command.");
                return false;
            }
            log.info("Convert " + region.toHeadString() + " completed!");
        }
        return true;
    }

    private boolean getSingleRegionData(Region region, BufferedWriter bufferedWriter) throws Exception {
        // get cpg position list
        List<Integer> cpgPosList = util.parseCpgFile(args.getCpgPath(), region);
        if (cpgPosList.size() < 1) {
            log.info("remove chromsome:" + region.getChrom() + " due to the size of cpg is 0.");
            return true;
        }
        Integer cpgStartIndex = 0;
        SamReader samReader = SamReaderFactory.makeDefault().open(inputFile);
        SAMRecordIterator samRecordIterator = samReader.query(region.getChrom(), region.getStart(), region.getEnd(),true);
        Map<String, List<MHapInfo>> tempMHapMap = new HashMap<>();
        long samCnt = 0l; // 处理的sam数量
        while (samRecordIterator.hasNext()) {
            samCnt++;
            if (samCnt % 1000000 == 0) { // 每一百万条打印进度
                log.info("Read sam/bam "  + region.getChrom() + " completed "+ samCnt + " reads.");
            }

            // 获取sam下一行
            SAMRecord samRecord = samRecordIterator.next();
            if (samRecord.getReadLength() == 0) {
                log.error("The read length is 0.");
                continue;
            }

            // 过滤比对质量
            if (samRecord.getReadUnmappedFlag() || samRecord.isSecondaryAlignment() ||
                    samRecord.getReadFailsVendorQualityCheckFlag() || samRecord.getDuplicateReadFlag() ||
                    samRecord.getSupplementaryAlignmentFlag() ) {
                continue;
            }

            // 获取XM标签的值
            String xmTag = samRecord.getStringAttribute("XM");
            if (xmTag!= null && !xmTag.equals("")) {
                if (xmTag.contains("X") || xmTag.contains("H") || xmTag.contains("U")) {
                    continue;
                }
            }

            // 获取正负链信息
            StrandType strand = StrandType.UNKNOWN;
            if (args.isNonDirectional()) { // 无方向
                strand = StrandType.UNKNOWN;
            } else {
                if (samRecord.getReadPairedFlag() && samRecord.getProperPairFlag()) { // 同时含1和2
                    if (samRecord.getFirstOfPairFlag()) { // 含64
                        if (samRecord.getReadNegativeStrandFlag()) { // 含16
                            strand = StrandType.MINUS;
                        } else if (samRecord.getMateNegativeStrandFlag()) { // 含32
                            strand = StrandType.PLUS;
                        }
                    } else if (samRecord.getSecondOfPairFlag()) { // 含128
                        if (samRecord.getReadNegativeStrandFlag()) { // 含16
                            strand = StrandType.PLUS;
                        } else if (samRecord.getMateNegativeStrandFlag()) { // 含32
                            strand = StrandType.MINUS;
                        }
                    }
                } else if ((samRecord.getFlags() & 1) == 0 && (samRecord.getFlags() & 2) == 0) { // 同时不含1和2
                    if (samRecord.getReadNegativeStrandFlag()) { // 含16
                        strand = StrandType.MINUS;
                    } else { // 其他
                        strand = StrandType.PLUS;
                    }
                } else {
                    continue;
                }
            }

            // 获取经过该read的CpG位点位置
            Integer read_start = samRecord.getStart();
            Integer read_end = samRecord.getStart() + samRecord.getReadLength() - 1;
            if (strand == StrandType.MINUS) { // 负链往前移动一位
                read_start--;
                read_end--;
            }
            List<Integer> cpgPosListInRegion = new ArrayList<>();
            while (cpgStartIndex > 0 && cpgPosList.get(cpgStartIndex) >= read_start) { // 先移动到start前面
                cpgStartIndex--;
            }
            while (cpgStartIndex < cpgPosList.size() - 1 && cpgPosList.get(cpgStartIndex) < read_start) { // 获取read经过的第一个cpg位点
                cpgStartIndex++;
            }
            Integer cpgCnt = 0; // read经过的cpg位点个数
            while (cpgStartIndex + cpgCnt < cpgPosList.size() && cpgPosList.get(cpgStartIndex + cpgCnt) <= read_end) {
                cpgPosListInRegion.add(cpgPosList.get(cpgStartIndex + cpgCnt));
                cpgCnt++;
            }
            if (cpgCnt == 0) {
                // log.error("remove read:" + samRecord.getReadName() + " due to the size of cpg is 0.");
                continue;
            }

            // 获取CpG位点甲基化信息
            Object[] getHaploStringOutput = getHaploString(samRecord, cpgPosListInRegion, cpgCnt, strand);
            String haploString = (String) getHaploStringOutput[0];
            List<Integer> qualityList = (List<Integer>) getHaploStringOutput[1];
            if (haploString.equals("")) {
                continue;
            }
            String haplotype = getHaplotype(haploString, strand);
            if (haplotype.matches(".*[a-zA-z].*") || haplotype.equals("") || haplotype.length() < cpgCnt) {
                continue;
            }

            // mHap数据赋值
            String readName = samRecord.getReadName();
            MHapInfo mHapInfo = new MHapInfo(region.getChrom(), cpgPosListInRegion.get(0), cpgPosListInRegion.get(cpgCnt -1),
                    haplotype, 1, strand.getStrandFlag(), cpgPosListInRegion, haploString, qualityList, readName);

//            if (cpgPosListInRegion.get(0) == 3127 && cpgPosListInRegion.get(cpgCnt -1) == 3173 && haplotype.equals("001")) {
//                log.info(mHapInfo.getReadName());
//            }

            // 合并索引相同的行
            if (tempMHapMap.containsKey(readName)) {
                tempMHapMap.get(readName).add(mHapInfo);
            } else {
                List<MHapInfo> mHapInfoList = new ArrayList<>();
                mHapInfoList.add(mHapInfo);
                tempMHapMap.put(readName, mHapInfoList);
            }
        }

        Map<String, MHapInfo> outputMHapMap = new HashMap<>();
        for (String readName : tempMHapMap.keySet()) {
            List<MHapInfo> mHapInfoList = tempMHapMap.get(readName);
            if (mHapInfoList.size() == 2) {
                MHapInfo mHapInfoF = mHapInfoList.get(0);
                MHapInfo mHapInfoR = mHapInfoList.get(1);
                if (pairedEndCheck(mHapInfoF, mHapInfoR)) {
                    MHapInfo mHapInfoMerged = pairedEndMerge(mHapInfoF, mHapInfoR);
                    if (outputMHapMap.containsKey(mHapInfoMerged.indexByReadAndStrand())) {
                        outputMHapMap.get(mHapInfoMerged.indexByReadAndStrand()).setCnt(
                                outputMHapMap.get(mHapInfoMerged.indexByReadAndStrand()).getCnt() + 1);
                    } else {
                        outputMHapMap.put(mHapInfoMerged.indexByReadAndStrand(), mHapInfoMerged);
                    }
                } else {
                    for (MHapInfo mHapInfo : mHapInfoList) {
                        if (outputMHapMap.containsKey(mHapInfo.indexByReadAndStrand())) {
                            outputMHapMap.get(mHapInfo.indexByReadAndStrand()).setCnt(
                                    outputMHapMap.get(mHapInfo.indexByReadAndStrand()).getCnt() + 1);
                        } else {
                            outputMHapMap.put(mHapInfo.indexByReadAndStrand(), mHapInfo);
                        }
                    }
                }
            } else {
                for (MHapInfo mHapInfo : mHapInfoList) {
                    if (outputMHapMap.containsKey(mHapInfo.indexByReadAndStrand())) {
                        outputMHapMap.get(mHapInfo.indexByReadAndStrand()).setCnt(
                                outputMHapMap.get(mHapInfo.indexByReadAndStrand()).getCnt() + 1);
                    } else {
                        outputMHapMap.put(mHapInfo.indexByReadAndStrand(), mHapInfo);
                    }
                }
            }
        }

        // 对mHap数据进行排序
        List<Map.Entry<String, MHapInfo>> outputMHapMapSorted = new ArrayList<Map.Entry<String, MHapInfo>>(outputMHapMap.entrySet());
        Collections.sort(outputMHapMapSorted, MHAP_ENTRY_ORDER); //升序排序

        for(Map.Entry<String, MHapInfo> mHapInfo : outputMHapMapSorted) {
            bufferedWriter.write(mHapInfo.getValue().print() + "\n");
        }

        return true;
    }

    private Object[] getHaploString(SAMRecord samRecord, List<Integer> cpgPosList, Integer cpgCnt, StrandType strand) {
        // 获取read甲基化位点的碱基序列
        String haploString = ""; // 甲基化位点的碱基序列
        List<Integer> qualityList = new ArrayList<>(); // 甲基化位点的质量值列表
        Integer read_start = samRecord.getStart();
        Integer read_end = samRecord.getStart() + samRecord.getReadLength() - 1;
        String readString = samRecord.getReadString();
        byte[] baseQualities = samRecord.getBaseQualities();
        for (int i = 0; i < cpgCnt; i++) {
            Integer pos = 0; // 偏移量
            if (strand == StrandType.UNKNOWN || strand == StrandType.PLUS) {
                if (cpgPosList.get(i) < read_start) {
                    continue;
                } else if (cpgPosList.get(i) > read_end) {
                    break;
                }
                pos = cpgPosList.get(i) - read_start;
            } else {
                if (cpgPosList.get(i) < read_start - 1) {
                    continue;
                } else if (cpgPosList.get(i) > read_end - 1) {
                    break;
                }
                pos = cpgPosList.get(i) - read_start + 1;
            }

            if (pos >= samRecord.getReadLength() || pos < 0) {
                continue;
            }

            haploString += String.valueOf(readString.charAt(pos));
            qualityList.add(Integer.valueOf(baseQualities[pos]));
        }

        return new Object[]{haploString, qualityList};
    }

    private String getHaplotype(String haploString, StrandType strand) {
        // 获取甲基化状态信息
        String haplotype = ""; // 甲基化位点的甲基化状态序列 0-未甲基化 1-甲基化
        for (int i = 0; i < haploString.length(); i++) {
            if (strand == StrandType.UNKNOWN || strand == StrandType.PLUS) {
                if (haploString.charAt(i) == 'C') {
                    if (args.getMode().equals("BS")) {
                        haplotype += "1";
                    } else {
                        haplotype += "0";
                    }
                } else if (haploString.charAt(i) == 'T') {
                    if (args.getMode().equals("BS")) {
                        haplotype += "0";
                    } else {
                        haplotype += "1";
                    }
                } else {
                    haplotype += haploString.charAt(i);
//                    log.info("Direction + or * : beg: " + samRecord.getStart() + ", end:" + samRecord.getEnd()
//                             + " nucleobases error:" + haplotype);
                }
            } else {
                if (haploString.charAt(i) == 'G') {
                    if (args.getMode().equals("BS")) {
                        haplotype += "1";
                    } else {
                        haplotype += "0";
                    }
                } else if (haploString.charAt(i) == 'A') {
                    if (args.getMode().equals("BS")) {
                        haplotype += "0";
                    } else {
                        haplotype += "1";
                    }
                } else {
                    haplotype += haploString.charAt(i);
//                    log.info("Direction - : beg: " + samRecord.getStart() + ", end:" + samRecord.getEnd()
//                             + " nucleobases error:" + haplotype);
                }
            }
        }

        return haplotype;
    }

    private boolean pairedEndCheck(MHapInfo mHapInfoF, MHapInfo mHapInfoR) {
        if (!mHapInfoF.getChrom().equals(mHapInfoR.getChrom())) {
            return false;
        }
        boolean checkF = mHapInfoF.getCpgPosList().get(mHapInfoF.getCpgPosList().size() - 1)
                >= mHapInfoR.getCpgPosList().get(0);
        boolean checkR = mHapInfoR.getCpgPosList().get(mHapInfoR.getCpgPosList().size() - 1)
                >= mHapInfoF.getCpgPosList().get(0);
        return (checkF && checkR) || (!checkF && !checkR);
    }

    private MHapInfo pairedEndMerge(MHapInfo mHapInfoF, MHapInfo mHapInfoR) {
        Map<Integer, String> mergedSEQ = new HashMap<>();
        Map<Integer, Integer> mergedQUL = new HashMap<>();
        Map<Integer, String> mergedMet = new HashMap<>();

        List<Integer> cpgPosListF = mHapInfoF.getCpgPosList();
        String cpgStringF = mHapInfoF.getCpg();
        String haploStringF = mHapInfoF.getHaploString();
        List<Integer> qualityListF = mHapInfoF.getQualityList();
        for (int i = 0; i < cpgPosListF.size(); i++) {
            Integer pos = cpgPosListF.get(i);
            mergedSEQ.put(pos, String.valueOf(haploStringF.charAt(i)));
            mergedQUL.put(pos, qualityListF.get(i));
            mergedMet.put(pos, String.valueOf(cpgStringF.charAt(i)));
        }

        List<Integer> cpgPosListR = mHapInfoR.getCpgPosList();
        String cpgStringR = mHapInfoR.getCpg();
        String haploStringR = mHapInfoR.getHaploString();
        List<Integer> qualityListR = mHapInfoR.getQualityList();
        for (int i = 0; i < cpgPosListR.size(); i++) {
            Integer pos = cpgPosListR.get(i);
            if (!mergedMet.containsKey(pos) || (qualityListR.get(i) > mergedQUL.get(pos))) {
                mergedSEQ.put(pos, String.valueOf(haploStringR.charAt(i)));
                mergedQUL.put(pos, qualityListR.get(i));
                mergedMet.put(pos, String.valueOf(cpgStringR.charAt(i)));
            }
        }

        // 合并后的cpg位置列表排序
        List<Integer> cpgPosListMerged = new ArrayList<>(mergedMet.keySet());
        Collections.sort(cpgPosListMerged);

        // 输出排序后的键值对
        String haploString = "";
        String haplotype = "";
        List<Integer> qualityList = new ArrayList<>();
        for (Integer pos : cpgPosListMerged) {
            haplotype += mergedMet.get(pos);
            haploString += mergedSEQ.get(pos);
            qualityList.add(mergedQUL.get(pos));
        }

        MHapInfo mHapInfoMerged = new MHapInfo(mHapInfoF.getChrom(), cpgPosListMerged.get(0),
                cpgPosListMerged.get(cpgPosListMerged.size() - 1), haplotype, 1, mHapInfoF.getStrand(),
                cpgPosListMerged, haploString, qualityList, mHapInfoF.getReadName());
        return mHapInfoMerged;
    }

}
